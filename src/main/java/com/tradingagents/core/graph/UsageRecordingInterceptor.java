package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.interceptor.ModelCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelInterceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelResponse;
import org.springframework.ai.chat.model.ChatResponse;

/**
 * 模型调用拦截器：把每次真实 LLM 调用的 token usage 累计进 {@link RunMetrics}
 * （替代 output.length()/2 近似计数）。
 *
 * 必须置于拦截链最内层（最后加入）：兜底/重试的每次成功调用都恰好经过一次；
 * 工具循环的每一轮 LLM 调用各走一遍链，天然按次累计。
 * 调用异常时不产生 usage（真实抛出语义下不会出现伪成功文本），由节点失败路径兜住。
 */
final class UsageRecordingInterceptor extends ModelInterceptor {

    private final RunMetrics metrics;

    UsageRecordingInterceptor(RunMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    public ModelResponse interceptModel(ModelRequest request, ModelCallHandler handler) {
        ModelResponse response = handler.call(request);
        ChatResponse chat = response.getChatResponse();
        if (chat != null && chat.getMetadata() != null && chat.getMetadata().getUsage() != null) {
            Integer total = chat.getMetadata().getUsage().getTotalTokens();
            if (total != null && total > 0) {
                metrics.addTokens(total);
            }
        }
        return response;
    }

    @Override
    public String getName() {
        return "UsageRecording";
    }
}
