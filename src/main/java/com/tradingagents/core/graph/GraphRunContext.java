package com.tradingagents.core.graph;

import com.tradingagents.core.event.GraphEvent;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 单次执行的运行期附件：SSE 事件出口、执行度量、阶段断点回调。
 * 建图时（PipelineService.buildGraph）闭包进节点包装动作；每次分析新建，随请求生命周期。
 */
public record GraphRunContext(
        Consumer<GraphEvent> events,
        RunMetrics metrics,
        StageCheckpointListener checkpoints) {

    /** 阶段完成（业务断点）：在阶段末屏障节点动作内回调，stateData 为该时刻 OverAllState 快照 */
    public interface StageCheckpointListener {
        void onStageComplete(int stageIndex, String stageId, Map<String, Object> stateData);
    }

    public void emit(GraphEvent event) {
        if (events != null) {
            events.accept(event);
        }
    }
}
