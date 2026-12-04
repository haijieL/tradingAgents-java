package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.streaming.RunEvent;
import com.alibaba.cloud.ai.graph.streaming.StreamOptions;
import com.tradingagents.core.event.GraphEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RunEvent → GraphEvent 图级映射契约：桥接只消费根作用域的 RUN_STARTED/RUN_COMPLETED/RUN_FAILED，
 * 节点/阶段级事件与分支子图事件（fork 子 runner、非 root 作用域）一律不映射——
 * 事件序列由包装动作直发保证（见 RunEventSseBridge 类注释的 2.1.0.1 fork 实测依据）
 */
class RunEventSseBridgeTest {

    private static final AtomicLong SEQ = new AtomicLong();

    record Bridge(RunEventSseBridge bridge, List<GraphEvent> events) {
        List<String> types() {
            return events.stream().map(e -> e.type().name()).toList();
        }
    }

    static Bridge bridge() {
        List<GraphEvent> events = new ArrayList<>();
        GraphRunContext run = new GraphRunContext(events::add, new RunMetrics(), null);
        return new Bridge(new RunEventSseBridge(run, "600519"), events);
    }

    /** 主图作用域（namespace 仅 graph 段，root()=true） */
    private static RunEvent rootEvent(RunEvent.Type type, RunEvent.Data data) {
        return new RunEvent(1, "run-1", SEQ.incrementAndGet(), type,
                new RunEvent.Scope(List.of(new RunEvent.PathSegment(
                        RunEvent.ScopeKind.GRAPH, "analysis", "g1")), null, null, null, null), data);
    }

    /** 分支子图/嵌套作用域（namespace 含 node/branch 段，root()=false） */
    private static RunEvent scopedEvent(RunEvent.Type type, String nodeId, RunEvent.Data data) {
        return new RunEvent(1, "run-1", SEQ.incrementAndGet(), type,
                new RunEvent.Scope(List.of(
                        new RunEvent.PathSegment(RunEvent.ScopeKind.GRAPH, "analysis", "g1"),
                        new RunEvent.PathSegment(RunEvent.ScopeKind.BRANCH, "branch-1", "b1"),
                        new RunEvent.PathSegment(RunEvent.ScopeKind.NODE, nodeId, nodeId + "-exec")),
                        nodeId, nodeId + "-exec", null, null), data);
    }

    private static void feed(RunEventSseBridge bridge, RunEvent... events) {
        for (RunEvent e : events) {
            bridge.onEvent(e);
        }
    }

    @Test
    void streamOptionsMustSubscribeUpdatesChannel() {
        // STATE_UPDATE 不在框架默认通道集内（defaults 只有 LIFECYCLE+MESSAGES）；S2 节点流式化要在此通道集上扩展
        assertThat(SaaGraphRunner.STREAM_OPTIONS.channels())
                .containsExactlyInAnyOrder(RunEvent.Channel.LIFECYCLE, RunEvent.Channel.UPDATES);
    }

    @Test
    void runStartedMapsGraphStartExactlyOnce() {
        Bridge b = bridge();
        // 重复 RUN_STARTED（fork 子图再入等场景）不得产生第二个 graphStart
        feed(b.bridge(),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)));

        assertThat(b.types()).containsExactly("GRAPH_START");
        assertThat(b.events.get(0).data()).isEqualTo("600519");
    }

    @Test
    void runCompletedMapsGraphCompleteAndCarriesFinalState() {
        Bridge b = bridge();
        feed(b.bridge(),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)),
                rootEvent(RunEvent.Type.RUN_COMPLETED,
                        new RunEvent.State(Map.of(StateKeys.FINAL_DECISION, "最终决策"))));

        assertThat(b.types()).containsExactly("GRAPH_START", "GRAPH_COMPLETE");
        assertThat(b.events.get(1).data()).startsWith("总耗时: ");
        assertThat(b.bridge.finalState()).containsEntry(StateKeys.FINAL_DECISION, "最终决策");
        assertThat(b.bridge.failure()).isNull();
    }

    @Test
    void nonRootRunEventsAreIgnored() {
        // fork 分支子图的 RUN_*/NODE_* 事件（E2E A2 实测会重复/乱序）不得污染主图事件序列
        Bridge b = bridge();
        feed(b.bridge(),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)),
                scopedEvent(RunEvent.Type.RUN_STARTED, "market_analyst", new RunEvent.Lifecycle(null, null, null)),
                scopedEvent(RunEvent.Type.NODE_STARTED, "market_analyst", new RunEvent.Lifecycle(null, null, null)),
                scopedEvent(RunEvent.Type.STATE_UPDATE, "market_analyst",
                        new RunEvent.StateUpdate(List.of(Map.of(StateKeys.MARKET_REPORT, "分支写入")))),
                scopedEvent(RunEvent.Type.NODE_COMPLETED, "market_analyst", new RunEvent.Lifecycle(null, null, null)),
                scopedEvent(RunEvent.Type.RUN_COMPLETED, "market_analyst",
                        new RunEvent.State(Map.of(StateKeys.MARKET_REPORT, "分支局部状态"))),
                scopedEvent(RunEvent.Type.RUN_FAILED, "market_analyst", new RunEvent.Failure("IllegalState", "x")));

        assertThat(b.types()).containsExactly("GRAPH_START");
        assertThat(b.bridge.finalState()).isNull();
        assertThat(b.bridge.failure()).isNull();
    }

    @Test
    void nodeAndPhaseLevelEventsAreNotMapped() {
        // 节点/阶段级事件由 PipelineService 包装动作直发，桥接不得重复发射
        Bridge b = bridge();
        feed(b.bridge(),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)),
                rootEvent(RunEvent.Type.NODE_STARTED, new RunEvent.Lifecycle(null, null, null)),
                rootEvent(RunEvent.Type.STATE_UPDATE, new RunEvent.StateUpdate(
                        List.of(new LinkedHashMap<>(Map.of(StateKeys.MARKET_REPORT, "正文"))))),
                rootEvent(RunEvent.Type.NODE_COMPLETED, new RunEvent.Lifecycle(null, null, null)),
                rootEvent(RunEvent.Type.NODE_FAILED, new RunEvent.Failure("RuntimeException", "x")),
                rootEvent(RunEvent.Type.MODEL_COMPLETED, new RunEvent.ModelCompleted("c1", null, 1, 1, 2)),
                rootEvent(RunEvent.Type.RUN_COMPLETED, new RunEvent.State(Map.of())));

        assertThat(b.types()).containsExactly("GRAPH_START", "GRAPH_COMPLETE");
    }

    @Test
    void runFailedMapsGraphErrorAndExposesFailure() {
        Bridge b = bridge();
        feed(b.bridge(),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)),
                rootEvent(RunEvent.Type.RUN_FAILED, new RunEvent.Failure("RuntimeException", "boom")));

        assertThat(b.types()).containsExactly("GRAPH_START", "GRAPH_ERROR");
        assertThat(b.events.get(1).data()).isEqualTo("boom");
        assertThat(b.bridge.failure()).isNotNull();
        assertThat(b.bridge.failure().message()).isEqualTo("boom");
    }

    @Test
    void futureEventTypesDefaultToSkip() {
        // 未来框架新增事件类型不得炸桥
        RunEvent truncated = new RunEvent(1, "run-1", SEQ.incrementAndGet(), RunEvent.Type.TRUNCATED,
                new RunEvent.Scope(List.of(new RunEvent.PathSegment(
                        RunEvent.ScopeKind.GRAPH, "analysis", "g1")), null, null, null, null),
                new RunEvent.Truncated(1));
        Bridge b = bridge();
        feed(b.bridge(),
                rootEvent(RunEvent.Type.RUN_STARTED, new RunEvent.Lifecycle(null, null, null)),
                truncated);
        assertThat(b.types()).containsExactly("GRAPH_START");
    }
}
