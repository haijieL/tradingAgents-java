package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.streaming.RunEvent;
import com.tradingagents.core.event.GraphEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * RunEvent → GraphEvent 桥接：只映射<b>图级生命周期</b>——根作用域的
 * RUN_STARTED → graphStart、RUN_COMPLETED → graphComplete（载荷即终态数据，作 invoke 返回值）、
 * RUN_FAILED → GRAPH_ERROR。
 *
 * 节点/阶段级事件（nodeStart/nodeComplete/nodeError/phaseStart/phaseComplete）不在此映射，
 * 仍由 PipelineService 包装动作直发：2.1.0.1 的边级 fork 会把多目标边编译成
 * ParallelNode（id 复用 fork 源节点），分支经 BRANCH 子上下文 + candidate 缓冲 +
 * 子图 runner 执行，实测 RunEvent 在该路径重复 RUN_STARTED 且整支丢失 NODE_COMPLETED
 * （E2E A2 复现），节点级映射须等框架事件投递可靠后（S2 配套核实）再收敛。
 *
 * 非 root 作用域事件一律忽略（分支子图的启动/终态不得污染主图事件序列）。
 */
public class RunEventSseBridge {

    private static final Logger log = LoggerFactory.getLogger(RunEventSseBridge.class);

    private final GraphRunContext run;
    private final String stockCode;
    private final long startMs = System.currentTimeMillis();

    private final AtomicBoolean graphStarted = new AtomicBoolean();
    private final AtomicBoolean graphCompleted = new AtomicBoolean();
    private final AtomicReference<Map<String, Object>> finalState = new AtomicReference<>();
    private volatile RunEvent.Failure failure;

    RunEventSseBridge(GraphRunContext run, String stockCode) {
        this.run = run;
        this.stockCode = stockCode;
    }

    void onEvent(RunEvent event) {
        if (!event.scope().root()) {
            return;
        }
        switch (event.type()) {
            case RUN_STARTED -> {
                if (graphStarted.compareAndSet(false, true)) {
                    run.emit(GraphEvent.graphStart(stockCode));
                }
            }
            case RUN_COMPLETED -> onRunCompleted((RunEvent.State) event.data());
            case RUN_FAILED -> {
                failure = (RunEvent.Failure) event.data();
                log.error("Graph run failed for stock {}: {}", stockCode, failure.message());
                run.emit(new GraphEvent(GraphEvent.EventType.GRAPH_ERROR, null, "执行失败", failure.message(),
                        LocalDateTime.now()));
            }
            // NODE_*/其余通道不映射（节点级事件由包装动作直发，见类注释）
            default -> {
            }
        }
    }

    /** RUN_COMPLETED 载荷的终态数据（SaaGraphRunner 的返回值） */
    Map<String, Object> finalState() {
        return finalState.get();
    }

    /** RUN_FAILED 载荷；null = 正常结束 */
    RunEvent.Failure failure() {
        return failure;
    }

    private void onRunCompleted(RunEvent.State state) {
        if (!graphCompleted.compareAndSet(false, true)) {
            return;
        }
        finalState.set(state.values());
        run.emit(GraphEvent.graphComplete("总耗时: " + (System.currentTimeMillis() - startMs) + "ms"));
    }
}
