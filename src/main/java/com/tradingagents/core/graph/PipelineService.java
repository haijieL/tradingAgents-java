package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.AsyncEdgeAction;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.action.EdgeAction;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.core.event.GraphEvent;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.api.repository.PipelineNodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 流水线服务 - 从 pipeline_node 表动态构建<b>单个 SAA StateGraph</b>。
 *
 * 每次分析调用时重新读取（支持热更新）。装配形态：
 * <pre>
 * START ──条件边(resume_stage 入口路由)──→ stage_i__entry
 * stage__entry: PHASE_START 事件（辩论段并初始化轮次计数）
 *   SINGLE/SEQUENTIAL: 线性链
 *   PARALLEL: 按模型分组——同模型组内串行链，异模型组间 fork/join（addParallelJoin）
 *   DEBATE:   条件边轮转（debate_round ≤ maxRounds 回首位辩手）
 * stage__exit: PHASE_COMPLETE 事件 + 业务断点回调（analysis_report.stage + state_snapshot）
 * </pre>
 * 节点/阶段级 SSE 事件由包装动作直发（2.1.0.1 边级 fork 的分支 RunEvent 投递不可靠，
 * 节点级事件不能走 RunEvent 映射，见 RunEventSseBridge）；图级事件（graphStart/graphComplete/
 * GRAPH_ERROR）由 SaaGraphRunner 经 RunEventSseBridge 从框架 RunEvent 映射。
 * 包装动作保持事件契约（辩论「(第N轮)」标签）、计时/token 统计、失败转 nodeError 不中断图——前端零改动。
 */
@Service
public class PipelineService {

    private static final Logger log = LoggerFactory.getLogger(PipelineService.class);

    private final PipelineNodeRepository nodeRepository;
    private final ReactAgentNodeFactory agentFactory;
    private final AgentModelConfigService modelConfigService;

    public PipelineService(PipelineNodeRepository nodeRepository,
                           ReactAgentNodeFactory agentFactory,
                           AgentModelConfigService modelConfigService) {
        this.nodeRepository = nodeRepository;
        this.agentFactory = agentFactory;
        this.modelConfigService = modelConfigService;
    }

    /**
     * 从数据库装配单图 (每次分析调用时重新读取，支持热更新)
     *
     * @param enabledAgentKeys 本次请求启用的节点 nodeKey 集合；null/空 = 全部启用。
     *                         与 pipeline_node.enabled（系统级开关）叠加过滤
     * @param run              本次执行的运行期附件（事件/度量/断点回调），闭包进节点动作
     */
    public SaaPipelineGraph buildGraph(Collection<String> enabledAgentKeys, GraphRunContext run) {
        List<StageSpec> specs = loadStageSpecs(enabledAgentKeys);
        List<List<PipelineNode>> stageNodeLists = new ArrayList<>(groupByStage(
                loadEnabledNodes(enabledAgentKeys)).values());
        try {
            return new SaaPipelineGraph(assemble(specs, stageNodeLists, run), specs);
        } catch (GraphStateException e) {
            throw new IllegalStateException("Failed to assemble analysis StateGraph", e);
        }
    }

    /**
     * 阶段规格（纯配置层，不建图）：断点续连反查（getResumeStageIndex）与此共用同一真相源
     */
    public List<StageSpec> loadStageSpecs(Collection<String> enabledAgentKeys) {
        return toSpecs(groupByStage(loadEnabledNodes(enabledAgentKeys)));
    }

    public SaaPipelineGraph buildGraph(Collection<String> enabledAgentKeys) {
        return buildGraph(enabledAgentKeys, new GraphRunContext(null, new RunMetrics(), null));
    }

    // ===== 配置装载与阶段划分 =====

    private List<PipelineNode> loadEnabledNodes(Collection<String> enabledAgentKeys) {
        List<PipelineNode> nodes = nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc();

        if (enabledAgentKeys != null && !enabledAgentKeys.isEmpty()) {
            nodes = nodes.stream()
                    .filter(n -> enabledAgentKeys.contains(n.getNodeKey()))
                    .toList();
        }

        if (nodes.isEmpty()) {
            throw new IllegalStateException(enabledAgentKeys == null || enabledAgentKeys.isEmpty()
                    ? "流水线配置为空，请在系统设置中配置分析节点"
                    : "所选 Agent 在流水线中均不存在或已被禁用");
        }
        return nodes;
    }

    private Map<Integer, List<PipelineNode>> groupByStage(List<PipelineNode> nodes) {
        return nodes.stream()
                .collect(Collectors.groupingBy(PipelineNode::getStageOrder, LinkedHashMap::new, Collectors.toList()));
    }

    private List<StageSpec> toSpecs(Map<Integer, List<PipelineNode>> stages) {
        List<StageSpec> specs = new ArrayList<>();
        int index = 0;
        for (var entry : stages.entrySet()) {
            List<PipelineNode> stageNodes = entry.getValue();
            String stageId = "stage_" + entry.getKey();
            String stageName = stageNodes.size() == 1
                    ? stageNodes.get(0).getDisplayName()
                    : stageNodes.get(0).getDisplayName() + " 等" + stageNodes.size() + "个";

            StageSpec.Mode mode;
            int rounds = 1;
            String stageType = stageNodes.get(0).getStageType();
            if ("DEBATE".equalsIgnoreCase(stageType) && stageNodes.size() >= 2) {
                mode = StageSpec.Mode.DEBATE;
                rounds = stageNodes.get(0).getDebateRounds() != null ? stageNodes.get(0).getDebateRounds() : 2;
            } else if (stageNodes.size() == 1) {
                mode = StageSpec.Mode.SINGLE;
            } else {
                mode = StageSpec.Mode.PARALLEL;
            }

            List<String> nodeIds = stageNodes.stream().map(PipelineNode::getNodeKey).toList();
            specs.add(new StageSpec(index++, stageId, stageName, mode, nodeIds, rounds));
        }
        log.info("Built dynamic pipeline with {} stages, {} nodes", stages.size(),
                stages.values().stream().mapToInt(List::size).sum());
        return specs;
    }

    // ===== 单图装配 =====

    private StateGraph assemble(List<StageSpec> specs, List<List<PipelineNode>> stageNodeLists,
                                GraphRunContext run) throws GraphStateException {
        StateGraph graph = new StateGraph(StateKeys::schema);

        // 节点与屏障（specs 与 stageNodeLists 同序：均来自 stageOrder 的 LinkedHashMap 分组）
        for (int s = 0; s < specs.size(); s++) {
            StageSpec spec = specs.get(s);
            List<String> nodeIds = spec.nodeIds();
            for (int n = 0; n < nodeIds.size(); n++) {
                final String nodeKey = nodeIds.get(n);
                PipelineNode node = stageNodeLists.get(s).stream()
                        .filter(p -> p.getNodeKey().equals(nodeKey)).findFirst().orElseThrow();
                // 辩论段末位辩手：动作内递增轮次计数，驱动条件边轮转（原 debateAction 语义）
                boolean lastDebater = spec.mode() == StageSpec.Mode.DEBATE && n == nodeIds.size() - 1;
                graph.addNode(node.getNodeKey(),
                        nodeAction(new DynamicPipelineAgent(node, agentFactory), spec, lastDebater, run));
            }
            graph.addNode(spec.entryNode(), entryAction(spec, run));
            graph.addNode(spec.exitNode(), exitAction(spec, run));
        }

        // 入口路由
        Map<String, String> entryMappings = new LinkedHashMap<>();
        for (StageSpec spec : specs) {
            entryMappings.put(String.valueOf(spec.index()), spec.entryNode());
        }
        entryMappings.put("done", StateGraph.END);
        graph.addConditionalEdges(StateGraph.START, AsyncEdgeAction.edge_async(entryRouter(specs)), entryMappings);

        // 阶段内部拓扑
        for (int i = 0; i < specs.size(); i++) {
            StageSpec spec = specs.get(i);
            List<String> path = new ArrayList<>();
            path.add(spec.entryNode());
            path.addAll(spec.nodeIds());
            path.add(spec.exitNode());

            switch (spec.mode()) {
                case DEBATE -> assembleDebate(graph, spec);
                case PARALLEL -> assembleParallel(graph, spec);
                default -> chain(graph, path);
            }

            // 阶段间顺序边（出口屏障 → 下一阶段入口屏障）
            if (i < specs.size() - 1) {
                graph.addEdge(spec.exitNode(), specs.get(i + 1).entryNode());
            } else {
                graph.addEdge(spec.exitNode(), StateGraph.END);
            }
        }
        return graph;
    }

    private void chain(StateGraph graph, List<String> path) throws GraphStateException {
        for (int i = 0; i < path.size() - 1; i++) {
            graph.addEdge(path.get(i), path.get(i + 1));
        }
    }

    private List<String> concat(String head, List<String> middle, String tail) {
        List<String> path = new ArrayList<>();
        path.add(head);
        path.addAll(middle);
        path.add(tail);
        return path;
    }

    /** 辩论：入口→辩手链式发言；末位辩手后条件边——轮次未到上限回首位辩手开新一轮，否则进出口屏障 */
    private void assembleDebate(StateGraph graph, StageSpec spec) throws GraphStateException {
        List<String> debaters = spec.nodeIds();
        // 线性链只连到末位辩手（出口屏障由条件边 "stop" 进入，不在链上）
        List<String> path = new ArrayList<>();
        path.add(spec.entryNode());
        path.addAll(debaters);
        chain(graph, path);

        EdgeAction router = state -> {
            int round = state.<Integer>value(StateKeys.DEBATE_ROUND).orElse(1);
            return round <= spec.maxRounds() ? "continue" : "stop";
        };
        graph.addConditionalEdges(debaters.get(debaters.size() - 1), AsyncEdgeAction.edge_async(router),
                Map.of("continue", debaters.get(0), "stop", spec.exitNode()));
    }

    /**
     * 并行：按模型分组（原 GraphExecutor.executeParallel 语义）——同模型组内串行（避免打满
     * 单一 API key 触发限流），异模型组间 fork/join 并发（SAA ParallelEdgeProcessor）
     */
    private void assembleParallel(StateGraph graph, StageSpec spec) throws GraphStateException {
        Map<String, List<String>> modelGroups = new LinkedHashMap<>();
        for (String nodeId : spec.nodeIds()) {
            modelGroups.computeIfAbsent(modelKey(nodeId), k -> new ArrayList<>()).add(nodeId);
        }

        if (modelGroups.size() == 1) {
            log.info("All agents use same model [{}], executing sequentially", modelGroups.keySet().iterator().next());
            chain(graph, concat(spec.entryNode(), spec.nodeIds(), spec.exitNode()));
            return;
        }

        log.info("Agents use {} different models, executing groups in parallel", modelGroups.size());
        // 编译期会把多目标边的源节点替换成合成 ParallelNode（覆盖其 action），
        // fork 必须挂在专用过路节点上，入口屏障（phaseStart）才能保留自身动作
        String forkNode = spec.id() + "__fork";
        graph.addNode(forkNode, AsyncNodeAction.node_async((NodeAction) state -> Map.of()));
        List<String> heads = new ArrayList<>();
        List<String> tails = new ArrayList<>();
        for (List<String> group : modelGroups.values()) {
            heads.add(group.get(0));
            tails.add(group.get(group.size() - 1));
            chain(graph, group);
        }
        graph.addEdge(spec.entryNode(), forkNode);
        graph.addEdge(forkNode, heads);
        graph.addEdge(tails, spec.exitNode());
        graph.addParallelJoin(forkNode, spec.exitNode());
    }

    private EdgeAction entryRouter(List<StageSpec> specs) {
        return state -> {
            int from = state.<Integer>value(StateKeys.RESUME_STAGE).orElse(0);
            if (from >= specs.size()) {
                log.info("All stages already completed (resume index {}), nothing to execute", from);
                return "done";
            }
            int target = Math.max(0, from);
            for (int i = 0; i < target; i++) {
                log.info("Skipping stage {} ({}) - already completed", i, specs.get(i).id());
            }
            return String.valueOf(target);
        };
    }

    // ===== 节点动作（SSE 事件 + 计时/token + 失败转 nodeError 不中断图） =====

    private AsyncNodeAction nodeAction(DynamicPipelineAgent agent, StageSpec spec, boolean lastDebater,
                                       GraphRunContext run) {
        NodeAction action = (OverAllState state) -> {
            String label = agent.getDisplayName();
            int round = 1;
            if (spec.mode() == StageSpec.Mode.DEBATE) {
                round = state.<Integer>value(StateKeys.DEBATE_ROUND).orElse(1);
                label = label + " (第" + round + "轮)";
            }
            run.emit(GraphEvent.nodeStart(agent.getId(), label));
            long start = System.currentTimeMillis();
            try {
                DynamicPipelineAgent.ExecutionResult result = agent.invoke(state);
                long duration = System.currentTimeMillis() - start;
                run.metrics().recordTiming(agent.getId(), duration);
                // token 近似计数：output 长度 / 2
                run.metrics().addTokens(result.output() != null ? result.output().length() / 2 : 0);
                log.info("PipelineAgent [{}] completed in {}ms", agent.getId(), duration);
                run.emit(GraphEvent.nodeComplete(agent.getId(), label, result.output()));
                return withRoundIncrement(result.stateWrites(), spec, lastDebater, round);
            } catch (Exception e) {
                long duration = System.currentTimeMillis() - start;
                log.error("PipelineAgent [{}] failed after {}ms", agent.getId(), duration, e);
                run.metrics().recordTiming(agent.getId(), duration);
                run.emit(GraphEvent.nodeError(agent.getId(), label, e.getMessage()));
                return withRoundIncrement(Map.of(), spec, lastDebater, round);
            }
        };
        return AsyncNodeAction.node_async(action);
    }

    /** 辩论段末位辩手发言后递增轮次（成败皆递增，保证循环有界——原 debateAction 语义） */
    private Map<String, Object> withRoundIncrement(Map<String, Object> writes, StageSpec spec,
                                                   boolean lastDebater, int round) {
        if (!lastDebater) {
            return writes;
        }
        Map<String, Object> merged = new LinkedHashMap<>(writes);
        merged.put(StateKeys.DEBATE_ROUND, round + 1);
        return merged;
    }

    /** 入口屏障：PHASE_START（辩论段并初始化轮次计数，驱动条件边轮转） */
    private AsyncNodeAction entryAction(StageSpec spec, GraphRunContext run) {
        NodeAction action = state -> {
            run.emit(GraphEvent.phaseStart(spec.phaseName()));
            return spec.mode() == StageSpec.Mode.DEBATE
                    ? Map.<String, Object>of(StateKeys.DEBATE_ROUND, 1)
                    : Map.of();
        };
        return AsyncNodeAction.node_async(action);
    }

    /** 出口屏障：PHASE_COMPLETE + 业务断点回调（写 analysis_report.stage + state_snapshot） */
    private AsyncNodeAction exitAction(StageSpec spec, GraphRunContext run) {
        NodeAction action = state -> {
            run.emit(GraphEvent.phaseComplete(spec.phaseName()));
            if (run.checkpoints() != null) {
                try {
                    run.checkpoints().onStageComplete(spec.index(), spec.id(), state.data());
                } catch (Exception e) {
                    log.warn("Failed to save checkpoint at stage {}", spec.id(), e);
                }
            }
            return Map.of();
        };
        return AsyncNodeAction.node_async(action);
    }

    // ===== 模型分组 =====

    /** 获取agent的模型标识 (provider:modelName)，用于分组（原 GraphExecutor.getModelKey） */
    private String modelKey(String agentId) {
        var config = modelConfigService.getConfig(agentId);
        String provider = config.providerId();
        String modelName = config.modelName();
        if (provider == null) return "default";
        return provider + ":" + (modelName != null && !modelName.isEmpty() ? modelName : "default");
    }

    // ===== 其他 CRUD（不变） =====

    public List<PipelineNode> getAllNodes() {
        return nodeRepository.findAllByOrderByStageOrderAscPositionInStageAsc();
    }

    public PipelineNode save(PipelineNode node) {
        return nodeRepository.save(node);
    }

    public void delete(Long id) {
        nodeRepository.deleteById(id);
    }

    public Optional<PipelineNode> getById(Long id) {
        return nodeRepository.findById(id);
    }

    public void updateOrder(List<Map<String, Object>> orderList) {
        for (Map<String, Object> item : orderList) {
            Long id = Long.valueOf(item.get("id").toString());
            int stageOrder = Integer.parseInt(item.get("stageOrder").toString());
            int position = Integer.parseInt(item.get("positionInStage").toString());
            nodeRepository.findById(id).ifPresent(node -> {
                node.setStageOrder(stageOrder);
                node.setPositionInStage(position);
                nodeRepository.save(node);
            });
        }
    }
}
