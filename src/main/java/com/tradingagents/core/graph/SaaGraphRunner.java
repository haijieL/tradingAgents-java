package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.tradingagents.core.event.GraphEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * 单图执行器（Phase A SAA 化）：compile + invoke 一次完成整条分析链，
 * 取代原 GraphExecutor + SaaStageRunner（阶段循环 / 分段执行全部上移 SAA 框架）。
 * 仅保留 graph 级事件（GRAPH_START/GRAPH_COMPLETE/GRAPH_ERROR）与失败包装。
 */
public class SaaGraphRunner {

    private static final Logger log = LoggerFactory.getLogger(SaaGraphRunner.class);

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
        run.emit(GraphEvent.graphStart(stockCode));
        long startTime = System.currentTimeMillis();
        try {
            CompiledGraph compiled = pipeline.stateGraph().compile();
            OverAllState result = compiled.invoke(inputs)
                    .orElseThrow(() -> new IllegalStateException("Graph finished without result state"));
            long totalMs = System.currentTimeMillis() - startTime;
            run.emit(GraphEvent.graphComplete("总耗时: " + totalMs + "ms"));
            return result.data();
        } catch (Exception e) {
            log.error("Graph execution failed for stock: {}", stockCode, e);
            run.emit(new GraphEvent(GraphEvent.EventType.GRAPH_ERROR, null, "执行失败", e.getMessage(),
                    java.time.LocalDateTime.now()));
            throw new GraphExecutionException("Graph execution failed: " + e.getMessage(), e);
        }
    }

    public static class GraphExecutionException extends RuntimeException {
        public GraphExecutionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
