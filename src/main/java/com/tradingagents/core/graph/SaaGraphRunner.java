package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.streaming.RunEvent;
import com.alibaba.cloud.ai.graph.streaming.StreamOptions;
import com.tradingagents.core.event.GraphEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Set;

/**
 * 单图执行器：compile + streamEvents 驱动整条分析链，RunEvent 经 {@link RunEventSseBridge}
 * 映射为 SSE 事件流（阶段循环 / 分段执行由 SAA 框架承担）。
 * RUN_COMPLETED 载荷即终态数据；流正常结束但无终态视为异常；RUN_FAILED 转 GRAPH_ERROR
 * 并抛 {@link GraphExecutionException}（对外签名/异常契约不变）。
 */
public class SaaGraphRunner {

    private static final Logger log = LoggerFactory.getLogger(SaaGraphRunner.class);

    /** 只订阅 LIFECYCLE + UPDATES：默认通道集不含 UPDATES，缺它会静默丢光 STATE_UPDATE（nodeComplete 唯一来源） */
    static final StreamOptions STREAM_OPTIONS = new StreamOptions(
            Set.of(RunEvent.Channel.LIFECYCLE, RunEvent.Channel.UPDATES),
            false, false, false, 256, 256 * 1024);

    private final SaaPipelineGraph pipeline;
    private final GraphRunContext run;
    private final String stockCode;

    public SaaGraphRunner(SaaPipelineGraph pipeline, GraphRunContext run, String stockCode) {
        this.pipeline = pipeline;
        this.run = run;
        this.stockCode = stockCode;
    }

    /**
     * 执行整图，返回终态数据（键名见 {@link StateKeys}）
     */
    public Map<String, Object> invoke(Map<String, Object> inputs) {
        RunEventSseBridge bridge = new RunEventSseBridge(run, stockCode);
        try {
            CompiledGraph compiled = pipeline.stateGraph().compile();
            compiled.streamEvents(inputs, RunnableConfig.builder().build(), STREAM_OPTIONS)
                    .doOnNext(bridge::onEvent)
                    .blockLast();
        } catch (Exception e) {
            log.error("Graph execution failed for stock: {}", stockCode, e);
            if (bridge.failure() == null) {
                run.emit(new GraphEvent(GraphEvent.EventType.GRAPH_ERROR, null, "执行失败", e.getMessage(),
                        java.time.LocalDateTime.now()));
            }
            throw new GraphExecutionException("Graph execution failed: " + failureMessage(bridge, e), e);
        }
        // RUN_FAILED 以终态事件收尾（流正常 complete），异常在此转换
        RunEvent.Failure failure = bridge.failure();
        if (failure != null) {
            log.error("Graph execution failed for stock: {}: {}", stockCode, failure.message());
            throw new GraphExecutionException("Graph execution failed: " + failure.message(), null);
        }
        Map<String, Object> state = bridge.finalState();
        if (state == null) {
            throw new IllegalStateException("Graph finished without result state");
        }
        return state;
    }

    private static String failureMessage(RunEventSseBridge bridge, Exception e) {
        return bridge.failure() != null ? bridge.failure().message() : e.getMessage();
    }

    public static class GraphExecutionException extends RuntimeException {
        public GraphExecutionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
