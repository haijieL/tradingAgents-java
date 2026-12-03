package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncEdgeAction;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.action.EdgeAction;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.tradingagents.core.event.GraphEvent;
import com.tradingagents.core.node.AgentNode;
import com.tradingagents.core.node.NodeResult;
import com.tradingagents.core.state.AgentState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 基于 SAA StateGraph 的阶段段执行器（Phase 3 编排层迁移）
 *
 * 每个阶段构建一个 StateGraph 子段并同步执行：
 * - 链式段（SINGLE / SEQUENTIAL / 并行阶段的同模型分组）：addNode + addEdge 线性链
 * - 辩论段：addConditionalEdges + SAA 状态计数器 debate_round 实现多轮轮转
 *
 * 职责边界（与 GraphExecutor 的分工）：
 * - 本类只管「阶段内部」的 SAA 编排；阶段循环、断点回调、phase 级事件、模型分组仍在 GraphExecutor
 * - 节点级按请求过滤在 PipelineService.buildGraph 建图时完成，进入本类的节点均已启用，
 *   节点动作内保持 SSE 事件契约（nodeStart/nodeComplete/nodeError 及辩论「(第N轮)」标签）、
 *   耗时与 token 统计——前端零改动
 */
public class SaaStageRunner {

    private static final Logger log = LoggerFactory.getLogger(SaaStageRunner.class);

    /** SAA 状态键：辩论当前轮次（1-based，末位辩手发言后 +1） */
    private static final String KEY_DEBATE_ROUND = "debate_round";
    /** SAA 状态键：辩论总轮数上限 */
    private static final String KEY_DEBATE_MAX_ROUNDS = "debate_max_rounds";

    private final AgentState state;
    private final Consumer<GraphEvent> eventListener;

    public SaaStageRunner(AgentState state, Consumer<GraphEvent> eventListener) {
        this.state = state;
        this.eventListener = eventListener;
    }

    /**
     * 链式段：按列表顺序串行执行（SINGLE 单节点、SEQUENTIAL、并行阶段的同模型分组）
     */
    public void runChain(List<AgentNode> nodes, String stageId) {
        if (nodes.isEmpty()) return;
        if (nodes.size() == 1) {
            // 单节点退化为直接执行，免建图开销
            executeAndEmit(nodes.get(0), nodes.get(0).getDisplayName());
            return;
        }
        try {
            StateGraph graph = newGraph();
            String first = nodes.get(0).getId();
            String last = nodes.get(nodes.size() - 1).getId();
            for (AgentNode node : nodes) {
                graph.addNode(node.getId(), chainAction(node));
            }
            graph.addEdge(StateGraph.START, first);
            for (int i = 0; i < nodes.size() - 1; i++) {
                graph.addEdge(nodes.get(i).getId(), nodes.get(i + 1).getId());
            }
            graph.addEdge(last, StateGraph.END);

            compileAndInvoke(graph, stageId, Map.of());
        } catch (GraphStateException e) {
            throw new IllegalStateException("Failed to build chain graph for stage " + stageId, e);
        }
    }

    /**
     * 辩论段：辩手按顺序轮流发言，条件边按 debate_round 与 maxRounds 决定轮转或结束
     */
    public void runDebate(List<AgentNode> debaters, int maxRounds, String stageId) {
        if (debaters.isEmpty()) return;
        if (debaters.size() == 1) {
            // 单辩手无对抗语义，退化为链式
            runChain(debaters, stageId);
            return;
        }
        try {
            StateGraph graph = newGraph();
            String first = debaters.get(0).getId();
            AgentNode lastNode = debaters.get(debaters.size() - 1);
            String last = lastNode.getId();

            for (int i = 0; i < debaters.size(); i++) {
                boolean isLast = i == debaters.size() - 1;
                graph.addNode(debaters.get(i).getId(), debateAction(debaters.get(i), isLast));
            }
            graph.addEdge(StateGraph.START, first);
            for (int i = 0; i < debaters.size() - 1; i++) {
                graph.addEdge(debaters.get(i).getId(), debaters.get(i + 1).getId());
            }
            // 末位辩手发言后：轮次未到上限 → 回到首位辩手开新一轮；否则结束
            EdgeAction router = state -> {
                int round = state.<Integer>value(KEY_DEBATE_ROUND).orElse(1);
                int max = state.<Integer>value(KEY_DEBATE_MAX_ROUNDS).orElse(maxRounds);
                return round <= max ? "continue" : "stop";
            };
            graph.addConditionalEdges(last, AsyncEdgeAction.edge_async(router),
                    Map.of("continue", first, "stop", StateGraph.END));

            compileAndInvoke(graph, stageId, Map.of(KEY_DEBATE_ROUND, 1, KEY_DEBATE_MAX_ROUNDS, maxRounds));
        } catch (GraphStateException e) {
            throw new IllegalStateException("Failed to build debate graph for stage " + stageId, e);
        }
    }

    // ===== 内部 =====

    /**
     * 统一的状态键策略：链式段不使用这两个键（节点动作返回空更新），仅辩论段读写。
     */
    private StateGraph newGraph() {
        return new StateGraph(() -> Map.of(
                KEY_DEBATE_ROUND, KeyStrategy.REPLACE,
                KEY_DEBATE_MAX_ROUNDS, KeyStrategy.REPLACE));
    }

    private void compileAndInvoke(StateGraph graph, String stageId, Map<String, Object> inputs)
            throws GraphStateException {
        CompiledGraph compiled = graph.compile();
        compiled.invoke(inputs);
        log.debug("Stage segment [{}] SAA graph completed", stageId);
    }

    /** 链式节点动作：原 executeNode 语义（nodeStart/nodeComplete/nodeError 事件） */
    private AsyncNodeAction chainAction(AgentNode node) {
        NodeAction action = (OverAllState s) -> {
            executeAndEmit(node, node.getDisplayName());
            return Map.of();
        };
        return AsyncNodeAction.node_async(action);
    }

    /**
     * 辩论节点动作：事件标签带「(第N轮)」；末位辩手发言后递增轮次计数（驱动条件边轮转）
     */
    private AsyncNodeAction debateAction(AgentNode node, boolean isLast) {
        NodeAction action = (OverAllState s) -> {
            int round = s.<Integer>value(KEY_DEBATE_ROUND).orElse(1);
            executeAndEmit(node, node.getDisplayName() + " (第" + round + "轮)");
            return isLast ? Map.of(KEY_DEBATE_ROUND, round + 1) : Map.of();
        };
        return AsyncNodeAction.node_async(action);
    }

    /** 原 GraphExecutor.executeNode + doExecuteNode 合并：跳过检查、计时/token、失败转 nodeError（不中断阶段） */
    private void executeAndEmit(AgentNode node, String label) {
        emit(GraphEvent.nodeStart(node.getId(), label));
        NodeResult result = doExecuteNode(node);
        if (result.success()) {
            emit(GraphEvent.nodeComplete(node.getId(), label, result.output()));
        } else {
            emit(GraphEvent.nodeError(node.getId(), label, result.errorMessage()));
        }
    }

    private NodeResult doExecuteNode(AgentNode node) {
        long start = System.currentTimeMillis();
        try {
            NodeResult result = node.execute(state);
            state.recordTiming(node.getId(), result.durationMs());
            state.addTokens(result.tokensUsed());
            return result;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            log.error("Node [{}] execution failed", node.getId(), e);
            state.recordTiming(node.getId(), duration);
            return NodeResult.failure(node.getId(), e.getMessage(), duration);
        }
    }

    private void emit(GraphEvent event) {
        if (eventListener != null) {
            eventListener.accept(event);
        }
    }
}
