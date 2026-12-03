package com.tradingagents.core.graph;

import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.core.event.GraphEvent;
import com.tradingagents.core.node.AgentNode;
import com.tradingagents.core.state.AgentState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 图执行器（Phase 3 编排层迁移后）
 *
 * 职责收窄为「阶段间」编排：阶段顺序循环、断点续连（startFromStage + 阶段完成回调）、
 * phase 级事件、并行阶段的模型分组外层（同模型串行保护 API 限流，异模型组间并行）。
 * 「阶段内部」的节点编排（线性链 / 辩论轮转）由 SAA StateGraph 子段承担（SaaStageRunner）。
 */
public class GraphExecutor {

    private static final Logger log = LoggerFactory.getLogger(GraphExecutor.class);

    private final AgentGraph graph;
    private final ExecutorService parallelExecutor;
    private final Consumer<GraphEvent> eventListener;
    private final AgentModelConfigService modelConfigService;

    public GraphExecutor(AgentGraph graph, Consumer<GraphEvent> eventListener,
                         AgentModelConfigService modelConfigService) {
        this.graph = graph;
        this.eventListener = eventListener;
        this.modelConfigService = modelConfigService;
        this.parallelExecutor = Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * 执行整个图
     */
    public AgentState execute(AgentState state) {
        return execute(state, 0, null);
    }

    /**
     * 从指定阶段开始执行 (断点续连)
     * @param startFromStage 从第几个阶段开始 (0-based)
     * @param stageCompleteListener 每阶段完成后的回调 (stageIndex, stageId)
     */
    public AgentState execute(AgentState state, int startFromStage,
                              java.util.function.BiConsumer<Integer, String> stageCompleteListener) {
        emit(GraphEvent.graphStart(state.getStockCode()));
        long startTime = System.currentTimeMillis();

        try {
            List<GraphNode> stages = graph.getStages();
            for (int i = 0; i < stages.size(); i++) {
                if (i < startFromStage) {
                    log.info("Skipping stage {} ({}) - already completed", i, stages.get(i).getId());
                    continue;
                }
                executeStage(stages.get(i), state);
                if (stageCompleteListener != null) {
                    stageCompleteListener.accept(i, stages.get(i).getId());
                }
            }
            long totalMs = System.currentTimeMillis() - startTime;
            emit(GraphEvent.graphComplete("总耗时: " + totalMs + "ms"));
        } catch (Exception e) {
            log.error("Graph execution failed for stock: {}", state.getStockCode(), e);
            emit(new GraphEvent(GraphEvent.EventType.GRAPH_ERROR, null, "执行失败", e.getMessage(), java.time.LocalDateTime.now()));
            throw new GraphExecutionException("Graph execution failed: " + e.getMessage(), e);
        } finally {
            parallelExecutor.shutdown();
        }

        return state;
    }

    private void executeStage(GraphNode stage, AgentState state) {
        emit(GraphEvent.phaseStart(stage.getPhaseName()));

        SaaStageRunner runner = new SaaStageRunner(state, eventListener);
        switch (stage.getMode()) {
            case SINGLE, SEQUENTIAL -> runner.runChain(stage.getNodes(), stage.getId());
            case PARALLEL -> executeParallel(stage, state, runner);
            case DEBATE -> runner.runDebate(stage.getNodes(), stage.getMaxRounds(), stage.getId());
        }

        emit(GraphEvent.phaseComplete(stage.getPhaseName()));
    }

    /**
     * 智能并行 - 按模型分组（自研分组保留为外层，3.2 决策）：同模型串行（避免打满单一 API key 触发限流），
     * 不同模型组间并行、组内串行。每组跑一个 SAA 链式子段。
     */
    private void executeParallel(GraphNode stage, AgentState state, SaaStageRunner runner) {
        // 按模型分组
        Map<String, List<AgentNode>> modelGroups = new LinkedHashMap<>();
        for (AgentNode node : stage.getNodes()) {
            String modelKey = getModelKey(node.getId());
            modelGroups.computeIfAbsent(modelKey, k -> new ArrayList<>()).add(node);
        }

        if (modelGroups.size() == 1) {
            // 所有agent用同一模型 → 纯串行
            log.info("All agents use same model [{}], executing sequentially", modelGroups.keySet().iterator().next());
            runner.runChain(stage.getNodes(), stage.getId());
        } else {
            // 不同模型 → 组间并行，组内串行
            log.info("Agents use {} different models, executing groups in parallel", modelGroups.size());
            List<CompletableFuture<Void>> groupFutures = new ArrayList<>();

            for (Map.Entry<String, List<AgentNode>> entry : modelGroups.entrySet()) {
                CompletableFuture<Void> future = CompletableFuture.runAsync(() ->
                        runner.runChain(entry.getValue(), stage.getId()), parallelExecutor);
                groupFutures.add(future);
            }

            CompletableFuture.allOf(groupFutures.toArray(new CompletableFuture[0])).join();
        }
    }

    /** 获取agent的模型标识 (provider:modelName)，用于分组 */
    private String getModelKey(String agentId) {
        if (modelConfigService == null) return "default";
        String provider = modelConfigService.getConfig(agentId).providerId();
        String modelName = modelConfigService.getConfig(agentId).modelName();
        if (provider == null) return "default";
        return provider + ":" + (modelName != null && !modelName.isEmpty() ? modelName : "default");
    }

    private void emit(GraphEvent event) {
        if (eventListener != null) {
            eventListener.accept(event);
        }
    }

    public static class GraphExecutionException extends RuntimeException {
        public GraphExecutionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
