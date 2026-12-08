package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver;
import com.alibaba.cloud.ai.graph.checkpoint.Checkpoint;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.streaming.RunEvent;
import com.tradingagents.api.entity.GraphCheckpoint;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import com.tradingagents.core.event.GraphEvent;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.api.repository.PipelineNodeRepository;
import com.tradingagents.config.AgentModelConfigService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.messages.AssistantMessage;
import reactor.core.Disposable;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * streamEvents × withResume × SaverConfig 崩溃续跑集成测试：不碰 DB、不碰 LLM
 * （ReactAgent mock，call 带可控延迟）。
 *
 * <p>框架行为事实（graph-core 2.1.0.1 sources 核实 + 本测试行为实证）：
 * <ul>
 *   <li>resume 判定在 {@code GraphRunnerContext} 构造器（有 HUMAN_FEEDBACK 元数据或
 *       checkpoint id 即 {@code initializeFromResume}）——invoke 与 streamEvents 共用
 *       GraphRunner.executeWithLease 一条路径，故 streamEvents 入口 withResume 同构生效</li>
 *   <li>{@code RunnableConfig.builder().threadId(..).resume().build()} 与
 *       {@code config.withResume()} 写同一元数据键（RunnableConfig.java:491-500）</li>
 *   <li>续跑从 checkpoint.nextNodeId 继续、checkpoint 节点不重跑、START/入口路由不遍历
 *       （GraphRunnerContext#initializeFromResume：nextNodeId=checkpoint.nextNodeId）</li>
 *   <li>put 每节点转换后调用（含 START 前一份）且 saver 异常沿
 *       addCheckpoint → buildNodeOutputAndAddCheckpoint 一路上抛使整图失败——边界过滤 saver
 *       的 catch-all 降级是正确性前提</li>
 *   <li>同进程中断在事件流的露出点 = RUN_PAUSED（载荷 RunEvent.Paused）</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class NativeCheckpointResumeTest {

    private static final String THREAD_ID = "analysis-777";

    @Mock
    private PipelineNodeRepository nodeRepository;
    @Mock
    private ReactAgentNodeFactory agentFactory;
    @Mock
    private AgentModelConfigService modelConfigService;

    /** 3 个单节点阶段：stage_1 市场分析师 / stage_2 消息面分析师 / stage_3 社情分析师 */
    private List<PipelineNode> threeSingleStages() {
        return List.of(
                node("market_analyst", "市场分析师", "ANALYST_MARKET", 1),
                node("news_analyst", "消息面分析师", "ANALYST_NEWS", 2),
                node("social_analyst", "社情分析师", "ANALYST_SOCIAL", 3));
    }

    private PipelineNode node(String nodeKey, String displayName, String contextType, int stageOrder) {
        PipelineNode n = new PipelineNode();
        n.setNodeKey(nodeKey);
        n.setDisplayName(displayName);
        n.setContextType(contextType);
        n.setStageOrder(stageOrder);
        n.setPositionInStage(0);
        n.setEnabled(true);
        n.setStageType("AUTO");
        n.setDebateRounds(2);
        // 字面量模板（零占位符）：渲染必成功，节点真实产出文本
        n.setUserPromptTemplate("请给出" + displayName + "的分析结论");
        return n;
    }

    private void stubModelConfig() {
        lenient().when(modelConfigService.getConfig(anyString()))
                .thenReturn(new AgentModelConfigService.AgentModelConfig("any", "any", "1", "qwen"));
    }

    /**
     * agentFactory.create → 按 nodeKey 生成 mock ReactAgent：call 睡 delayMs 后返回文本。
     * 首调用延迟（firstCallDelayMs）给"崩溃点取消"留窗口，续跑里的后续调用瞬时完成。
     */
    private void stubAgents(long firstCallDelayMs) throws Exception {
        AtomicInteger callCount = new AtomicInteger();
        when(agentFactory.create(any(PipelineNode.class), any(RunMetrics.class)))
                .thenAnswer(inv -> {
                    PipelineNode cfg = inv.getArgument(0);
                    ReactAgent agent = mock(ReactAgent.class);
                    when(agent.call(anyString())).thenAnswer(c -> {
                        if (callCount.incrementAndGet() <= 3) {
                            // 前 3 次调用（每节点崩溃演练的首跑）延迟，续跑调用瞬时完成
                            Thread.sleep(firstCallDelayMs);
                        }
                        return new AssistantMessage("结论:" + cfg.getNodeKey());
                    });
                    return agent;
                });
    }

    private PipelineService newService() {
        stubModelConfig();
        return new PipelineService(nodeRepository, agentFactory, modelConfigService);
    }

    private SaaPipelineGraph buildGraph(List<PipelineNode> nodes, GraphRunContext run) {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(nodes);
        return newService().buildGraph(null, run);
    }

    /**
     * 内存 RecordingSaver：记录每次 put（F1 实证 + 边界闩锁），latest-first 语义对齐框架 getLast。
     * storeAll=false 时只存储 {@code __exit} 边界 checkpoint（生产 DbCheckpointSaver 语义，
     * 崩溃点因此恒落在阶段边界上），putNodeIds 仍记录全部 attempted put。
     */
    static final class RecordingSaver implements BaseCheckpointSaver {
        final Map<String, java.util.LinkedList<Checkpoint>> threads = new java.util.concurrent.ConcurrentHashMap<>();
        final List<String> putNodeIds = new CopyOnWriteArrayList<>();
        final CountDownLatch boundaryLatch;
        final String watchBoundary;
        final boolean storeAll;

        RecordingSaver(String watchBoundary) {
            this(watchBoundary, true);
        }

        RecordingSaver(String watchBoundary, boolean storeAll) {
            this.watchBoundary = watchBoundary;
            this.storeAll = storeAll;
            this.boundaryLatch = new CountDownLatch(1);
        }

        @Override
        public java.util.Collection<Checkpoint> list(RunnableConfig config) {
            var q = threads.get(threadId(config));
            return q == null ? List.of() : List.copyOf(q);
        }

        @Override
        public Optional<Checkpoint> get(RunnableConfig config) {
            var q = threads.get(threadId(config));
            return q == null || q.isEmpty() ? Optional.empty() : Optional.of(q.peek());
        }

        @Override
        public RunnableConfig put(RunnableConfig config, Checkpoint checkpoint) {
            putNodeIds.add(checkpoint.getNodeId());
            if (watchBoundary.equals(checkpoint.getNodeId())) {
                boundaryLatch.countDown();
            }
            if (storeAll || checkpoint.getNodeId().endsWith("__exit")) {
                threads.computeIfAbsent(threadId(config), k -> new java.util.LinkedList<>()).addFirst(checkpoint);
            }
            return config;
        }

        @Override
        public Tag release(RunnableConfig config) {
            var removed = threads.remove(threadId(config));
            return new Tag(threadId(config), removed == null ? List.of() : List.copyOf(removed));
        }

        private static String threadId(RunnableConfig config) {
            return config.threadId().orElse(THREAD_ID_DEFAULT);
        }
    }

    private CompileConfig compileConfig(BaseCheckpointSaver saver) {
        return CompileConfig.builder()
                .saverConfig(SaverConfig.builder().register(saver).build())
                .build();
    }

    // ===== 全流程：每个节点转换后 put，含 START 前一份与全部边界 =====

    @Test
    void fullRunCheckpointsEveryTransitionIncludingBoundaries() throws Exception {
        stubAgents(0);
        RecordingSaver saver = new RecordingSaver("stage_1__exit");
        Queue<GraphEvent> events = new ConcurrentLinkedQueue<>();
        SaaPipelineGraph pipeline = buildGraph(threeSingleStages(),
                new GraphRunContext(events::add, new RunMetrics(), null));

        CompiledGraph compiled = pipeline.stateGraph().compile(compileConfig(saver));
        RunEventSseBridge bridge = new RunEventSseBridge(
                new GraphRunContext(events::add, new RunMetrics(), null), "600000");
        compiled.streamEvents(Map.of(), RunnableConfig.builder().threadId(THREAD_ID).build(),
                SaaGraphRunner.STREAM_OPTIONS)
                .doOnNext(bridge::onEvent)
                .blockLast();

        // START 前一份 checkpoint，且每个节点（含屏障与业务节点）转换后都有 put
        System.out.println("[full-run] put 序列: " + saver.putNodeIds);
        assertThat(saver.putNodeIds).first().isEqualTo(StateGraph.START);
        assertThat(saver.putNodeIds).containsSubsequence(
                StateGraph.START, "stage_1__entry", "market_analyst", "stage_1__exit",
                "stage_2__entry", "news_analyst", "stage_2__exit",
                "stage_3__entry", "social_analyst", "stage_3__exit");
        // 每节点转换恰好一 put：9 节点（3 阶段 × entry/业务/exit）+ START 前一份 = 10
        // （子序列断言已证明 6 个中间 checkpoint 存在——不过滤就会从阶段中间续跑）
        assertThat(saver.putNodeIds).hasSize(10);
        // 边界 checkpoint 的 nextNodeId 指向下一阶段入口屏障
        assertThat(saver.get(RunnableConfig.builder().threadId(THREAD_ID).build()))
                .hasValueSatisfying(cp -> {
                    assertThat(cp.getNodeId()).isEqualTo("stage_3__exit");
                    assertThat(cp.getNextNodeId()).isEqualTo(StateGraph.END);
                });
        assertThat(bridge.finalState()).isNotNull();
        assertThat(bridge.finalState()).containsEntry(StateKeys.MARKET_REPORT, "结论:market_analyst");
    }

    // ===== 崩溃续跑全链 + withResume 在 streamEvents 入口的传递姿势 =====

    @Test
    void crashAtStage1BoundaryThenResumeContinuesFromStage2() throws Exception {
        stubAgents(3000);
        // 边界过滤语义（生产 DbCheckpointSaver 同构）：崩溃点恒落在最近完成的阶段边界
        RecordingSaver saver = new RecordingSaver("stage_1__exit", false);
        Queue<GraphEvent> crashEvents = new ConcurrentLinkedQueue<>();
        SaaPipelineGraph pipeline = buildGraph(threeSingleStages(),
                new GraphRunContext(crashEvents::add, new RunMetrics(), null));

        // —— 第一次跑：stage_1__exit 落盘（闩锁触发）后立即 dispose 订阅模拟进程崩溃 ——
        CompiledGraph compiled = pipeline.stateGraph().compile(compileConfig(saver));
        RunnableConfig runConfig = RunnableConfig.builder().threadId(THREAD_ID).build();
        Disposable crashRun = compiled.streamEvents(Map.of(), runConfig, SaaGraphRunner.STREAM_OPTIONS)
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe();
        assertThat(saver.boundaryLatch.await(10, TimeUnit.SECONDS)).isTrue();
        crashRun.dispose();

        RunnableConfig latestProbe = RunnableConfig.builder().threadId(THREAD_ID).build();
        int putsAtCrash = saver.putNodeIds.size();
        // 崩溃点上 Latest checkpoint 在 stage_1 边界附近；stage_2 之后绝无 put（后续节点被取消）
        assertThat(putsAtCrash).isGreaterThanOrEqualTo(4);
        assertThat(saver.putNodeIds.subList(0, putsAtCrash)).doesNotContain(
                "stage_2__exit", "stage_3__entry", "stage_3__exit");

        // —— 续跑：新 CompiledGraph（进程重启语义）+ withResume + 空 inputs ——
        Queue<GraphEvent> resumeEvents = new ConcurrentLinkedQueue<>();
        RunMetrics resumeMetrics = new RunMetrics();
        SaaPipelineGraph pipeline2 = buildGraph(threeSingleStages(),
                new GraphRunContext(resumeEvents::add, resumeMetrics, null));
        CompiledGraph compiled2 = pipeline2.stateGraph().compile(compileConfig(saver));
        RunEventSseBridge bridge2 = new RunEventSseBridge(
                new GraphRunContext(resumeEvents::add, resumeMetrics, null), "600000");
        // builder().threadId(..).resume().build() 与 withResume() 写同一元数据键
        RunnableConfig resumeConfig = RunnableConfig.builder().threadId(THREAD_ID).resume().build();
        compiled2.streamEvents(Map.of(), resumeConfig, SaaGraphRunner.STREAM_OPTIONS)
                .doOnNext(bridge2::onEvent)
                .blockLast();

        // 续跑不含 stage_1 任何事件（checkpoint 节点不重跑、START/入口路由不遍历）
        assertThat(resumeEvents).noneMatch(e -> e.type() == GraphEvent.EventType.PHASE_START
                && "市场分析师".equals(e.nodeName()));
        assertThat(resumeEvents).noneMatch(e -> e.type() == GraphEvent.EventType.NODE_START
                && "market_analyst".equals(e.nodeId()));
        assertThat(resumeEvents).anyMatch(e -> e.type() == GraphEvent.EventType.PHASE_START
                && "消息面分析师".equals(e.nodeName()));
        assertThat(resumeEvents).anyMatch(e -> e.type() == GraphEvent.EventType.PHASE_START
                && "社情分析师".equals(e.nodeName()));

        // 续跑期间的 put 不再有 START（不遍历入口路由），从 stage_2__entry 起步
        List<String> resumePuts = saver.putNodeIds.subList(putsAtCrash, saver.putNodeIds.size());
        System.out.println("[resume] 续跑 put 序列: " + resumePuts);
        assertThat(resumePuts).first().isEqualTo("stage_2__entry");
        assertThat(resumePuts).contains("stage_2__exit", "stage_3__exit");

        // 终态 = checkpoint 携带的 stage_1 产出 + 续跑两阶段产出（checkpoint 是状态真相源）
        assertThat(bridge2.finalState()).isNotNull();
        assertThat(bridge2.finalState())
                .containsEntry(StateKeys.MARKET_REPORT, "结论:market_analyst")
                .containsEntry(StateKeys.NEWS_REPORT, "结论:news_analyst")
                .containsEntry(StateKeys.SOCIAL_REPORT, "结论:social_analyst");

        // 成功后手动 release 清行
        saver.release(resumeConfig);
        assertThat(saver.get(resumeConfig)).isEmpty();
    }

    // ===== interruptAfter × streamEvents 的中断露出点（记录性）=====

    @Test
    void interruptAfterSurfacesRunPausedOnLifecycleChannel() throws Exception {
        stubAgents(0);
        RecordingSaver saver = new RecordingSaver("stage_1__exit");
        SaaPipelineGraph pipeline = buildGraph(threeSingleStages(),
                new GraphRunContext(null, new RunMetrics(), null));

        CompileConfig config = CompileConfig.builder()
                .saverConfig(SaverConfig.builder().register(saver).build())
                .interruptAfter("stage_1__exit")
                .build();
        CompiledGraph compiled = pipeline.stateGraph().compile(config);

        Queue<RunEvent.Type> types = new ConcurrentLinkedQueue<>();
        Queue<Object> payloads = new LinkedBlockingQueue<>();
        compiled.streamEvents(Map.of(), RunnableConfig.builder().threadId(THREAD_ID).build(),
                SaaGraphRunner.STREAM_OPTIONS)
                .doOnNext(ev -> {
                    types.add(ev.type());
                    if (ev.data() != null && !(ev.data() instanceof RunEvent.State)) {
                        payloads.add(ev.data());
                    }
                })
                .blockLast();

        // 中断在 LIFECYCLE 通道以 RUN_PAUSED 收尾（载荷 Paused(InterruptionMetadata, checkpointId)），
        // 流正常 complete——未来 HITL 用 invokeAndGetResponse 或 RUN_PAUSED 事件皆可感知
        System.out.println("[interrupt] 事件序列: " + types);
        assertThat(types).contains(RunEvent.Type.RUN_PAUSED);
        assertThat(payloads).anyMatch(p -> p instanceof RunEvent.Paused);
    }

    // ===== SaaGraphRunner × 真实 DbCheckpointSaver：失败保留/续跑/成功清理 =====
    // 失败注入：边界落库后后续节点抛 Error（包装动作只 catch Exception，Error 直达框架）→
    // invoke 异常路径不 release，checkpoint 行保留；续跑 = 新 runner withResume + 空 inputs；
    // 成功路径 release 清行。

    @Test
    void runnerFailurePathRetainsCheckpointThenResumeReleases() throws Exception {
        GraphCheckpointRepository repo = mock(GraphCheckpointRepository.class);
        Map<String, String> rows = new ConcurrentHashMap<>();
        when(repo.findById(anyString())).thenAnswer(inv -> {
            String json = rows.get((String) inv.getArgument(0));
            if (json == null) {
                return Optional.empty();
            }
            GraphCheckpoint row = new GraphCheckpoint();
            row.setThreadId((String) inv.getArgument(0));
            row.setCheckpointJson(json);
            return Optional.of(row);
        });
        when(repo.save(any(GraphCheckpoint.class))).thenAnswer(inv -> {
            GraphCheckpoint row = inv.getArgument(0);
            rows.put(row.getThreadId(), row.getCheckpointJson());
            return row;
        });
        org.mockito.Mockito.doAnswer(inv -> {
            rows.remove(((GraphCheckpoint) inv.getArgument(0)).getThreadId());
            return null;
        }).when(repo).delete(any(GraphCheckpoint.class));

        JsonMapper mapper = JsonMapper.builder().build();
        AtomicBoolean crashArmed = new AtomicBoolean(true);
        AtomicInteger callCount = new AtomicInteger();
        when(agentFactory.create(any(PipelineNode.class), any(RunMetrics.class)))
                .thenAnswer(inv -> {
                    PipelineNode cfg = inv.getArgument(0);
                    ReactAgent agent = mock(ReactAgent.class);
                    when(agent.call(anyString())).thenAnswer(c -> {
                        if ("market_analyst".equals(cfg.getNodeKey())) {
                            Thread.sleep(200); // 给 stage_1__exit 落库留窗口
                        }
                        if (crashArmed.get() && !"market_analyst".equals(cfg.getNodeKey())) {
                            throw new AssertionError("simulated crash after stage_1 boundary");
                        }
                        return new AssistantMessage("结论:" + cfg.getNodeKey() + "#" + callCount.incrementAndGet());
                    });
                    return agent;
                });

        SaaPipelineGraph pipeline = buildGraph(threeSingleStages(),
                new GraphRunContext(null, new RunMetrics(), null));
        String threadId = SaaGraphRunner.threadIdFor(42L);
        DbCheckpointSaver saver = DbCheckpointSaver.forStageBoundaries(repo, mapper, pipeline.stages());

        // —— 失败首跑（后台线程）：stage_1__exit 落库后 news_analyst 抛 Error ——
        AtomicReference<Throwable> crashError = new AtomicReference<>();
        Thread crashThread = new Thread(() -> {
            try {
                new SaaGraphRunner(pipeline, new GraphRunContext(null, new RunMetrics(), null),
                        "600000", threadId, saver).invoke(Map.of());
            } catch (Throwable t) {
                crashError.set(t);
            }
        });
        crashThread.start();
        crashThread.join(15_000);

        // Error 被框架包装为 RUN_FAILED → runner catch 转 GraphExecutionException；release 均被跳过
        assertThat(crashError.get()).isInstanceOf(SaaGraphRunner.GraphExecutionException.class);
        // 失败路径不 release：checkpoint 行保留，且最新边界 = stage_1__exit
        assertThat(saver.get(threadId)).hasValueSatisfying(cp ->
                assertThat(cp.getNodeId()).isEqualTo("stage_1__exit"));
        assertThat(rows).containsKey(threadId);

        // —— 续跑：拆除故障注入，新 runner + withResume + 空 inputs；成功路径 release 清行 ——
        crashArmed.set(false);
        SaaPipelineGraph pipeline2 = buildGraph(threeSingleStages(),
                new GraphRunContext(null, new RunMetrics(), null));
        DbCheckpointSaver saver2 = DbCheckpointSaver.forStageBoundaries(repo, mapper, pipeline2.stages());
        Map<String, Object> finalState = new SaaGraphRunner(pipeline2, new GraphRunContext(null, new RunMetrics(), null),
                "600000", threadId, saver2).invoke(Map.of(), true);

        // market_report=#1 来自 checkpoint（崩溃跑的产出；若误从 START 重跑会变成 #2），
        // news/social 的 #2/#3 是续跑新产出——三值共同证明「checkpoint 状态 + 续跑节点」语义
        assertThat(finalState)
                .containsEntry(StateKeys.MARKET_REPORT, "结论:market_analyst#1")
                .containsEntry(StateKeys.NEWS_REPORT, "结论:news_analyst#2")
                .containsEntry(StateKeys.SOCIAL_REPORT, "结论:social_analyst#3");
        assertThat(rows).doesNotContainKey(threadId);
    }
}
