package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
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
 *
 * <p>原生断点：构造时给 {@code threadId + DbCheckpointSaver} 即启用——compile 带
 * SaverConfig（无 interruptAfter），框架每节点转换后调 saver.put（saver 内部做边界过滤），
 * resume 入口带 withResume + 空 inputs（checkpoint 是状态真相源，入口条件边路由在 resume
 * 下不被遍历）。成功路径手动 release 清行（框架默认不自动清）；失败路径不 release——
 * checkpoint 保留正是续跑所需。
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
    /** 原生断点线程 id（analysis-{reportId}）；null = 不启用原生 checkpoint */
    private final String threadId;
    private final DbCheckpointSaver checkpointSaver;

    public SaaGraphRunner(SaaPipelineGraph pipeline, GraphRunContext run, String stockCode) {
        this(pipeline, run, stockCode, null, null);
    }

    public SaaGraphRunner(SaaPipelineGraph pipeline, GraphRunContext run, String stockCode,
                          String threadId, DbCheckpointSaver checkpointSaver) {
        this.pipeline = pipeline;
        this.run = run;
        this.stockCode = stockCode;
        this.threadId = threadId;
        this.checkpointSaver = checkpointSaver;
    }

    /** 线程 id 约定：saver 行主键与 RunnableConfig.threadId 共用 */
    public static String threadIdFor(Long reportId) {
        return "analysis-" + reportId;
    }

    /**
     * 执行整图，返回终态数据（键名见 {@link StateKeys}）
     */
    public Map<String, Object> invoke(Map<String, Object> inputs) {
        return invoke(inputs, false);
    }

    /**
     * 执行整图；{@code resumeFromCheckpoint}=true 时带 withResume 从最新边界 checkpoint 续跑，
     * 此时 inputs 必须为空 Map（checkpoint.state 是真相源，传快照 inputs 会覆盖回去）。
     */
    public Map<String, Object> invoke(Map<String, Object> inputs, boolean resumeFromCheckpoint) {
        RunEventSseBridge bridge = new RunEventSseBridge(run, stockCode);
        RunnableConfig runnableConfig;
        try {
            RunnableConfig.Builder config = RunnableConfig.builder();
            if (threadId != null) {
                config.threadId(threadId);
                if (resumeFromCheckpoint) {
                    config.resume();
                }
            }
            runnableConfig = config.build();
            CompiledGraph compiled = threadId != null
                    ? pipeline.stateGraph().compile(CompileConfig.builder()
                            .saverConfig(SaverConfig.builder().register(checkpointSaver).build())
                            .build())
                    : pipeline.stateGraph().compile();
            compiled.streamEvents(inputs, runnableConfig, STREAM_OPTIONS)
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
        // RUN_FAILED 以终态事件收尾（流正常 complete，blockLast 不抛）——release 必须在
        // failure 判定之后：失败路径不得清理 checkpoint（保留正是续跑所需）
        RunEvent.Failure failure = bridge.failure();
        if (failure != null) {
            log.error("Graph execution failed for stock: {}: {}", stockCode, failure.message());
            throw new GraphExecutionException("Graph execution failed: " + failure.message(), null);
        }
        if (threadId != null) {
            checkpointSaver.release(runnableConfig);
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
