package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.interceptor.ModelCallHandler;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelInterceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelRequest;
import com.alibaba.cloud.ai.graph.agent.interceptor.ModelResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.List;

/**
 * 模型调用拦截器：挂在每次真实 LLM 调用的必经点上——
 *  - INFO 一行调用参数摘要（模型/温度、消息与工具数、prompt 体量、真实 token、耗时）；
 *  - DEBUG 输出完整 prompt 文本 + 本轮请求参数与工具定义清单（Agent 链路调试，含业务数据）；
 *  - token usage 累计进 {@link RunMetrics}（替代 output.length()/2 近似计数）。
 *
 * 必须置于拦截链最内层（最后加入）：兜底/重试的每次成功调用都恰好经过一次；
 * 工具循环的每一轮 LLM 调用各走一遍链，各自成行，天然按次累计。
 * 调用异常时不产生日志与 usage（真实抛出语义下不会出现伪成功文本），由节点失败路径兜住。
 */
final class UsageRecordingInterceptor extends ModelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(UsageRecordingInterceptor.class);

    private final String nodeKey;
    private final RunMetrics metrics;

    UsageRecordingInterceptor(String nodeKey, RunMetrics metrics) {
        this.nodeKey = nodeKey;
        this.metrics = metrics;
    }

    @Override
    public ModelResponse interceptModel(ModelRequest request, ModelCallHandler handler) {
        long start = System.nanoTime();
        ModelResponse response = handler.call(request);
        long durationMs = (System.nanoTime() - start) / 1_000_000;

        ChatResponse chat = response.getChatResponse();
        Usage usage = chat != null && chat.getMetadata() != null ? chat.getMetadata().getUsage() : null;
        if (usage != null && usage.getTotalTokens() != null && usage.getTotalTokens() > 0) {
            metrics.addTokens(usage.getTotalTokens());
        }

        ToolCallingChatOptions options = request.getOptions();
        // 服务端实际用的模型优先，请求侧配置兜底
        String model = firstNonBlank(
                chat != null && chat.getMetadata() != null ? chat.getMetadata().getModel() : null,
                options != null ? options.getModel() : null);

        List<Message> messages = request.getMessages();
        int promptChars = promptChars(request);
        Integer outputChars = null;
        if (chat != null && chat.getResult() != null && chat.getResult().getOutput() != null) {
            outputChars = textOf(chat.getResult().getOutput()).length();
        }

        log.info("LLM call [{}] model={} temperature={} messages={} tools={} promptChars={} outputChars={} "
                        + "promptTokens={} completionTokens={} totalTokens={} durationMs={}",
                nodeKey, model, options != null ? options.getTemperature() : null,
                messages.size(), request.getTools().size(), promptChars, outputChars,
                usage != null ? usage.getPromptTokens() : null,
                usage != null ? usage.getCompletionTokens() : null,
                usage != null ? usage.getTotalTokens() : null,
                durationMs);
        if (log.isDebugEnabled()) {
            log.debug("LLM prompt [{}] ({} chars):\n{}", nodeKey, promptChars, promptText(request));
        }
        return response;
    }

    /** system + 全部 messages 的文本总字符数（工具结果按 responseData 计） */
    private static int promptChars(ModelRequest request) {
        int chars = textOf(request.getSystemMessage()).length();
        for (Message message : request.getMessages()) {
            chars += textOf(message).length();
        }
        return chars;
    }

    /** DEBUG 用完整 prompt 文本：角色前缀逐条拼出（工具结果展开 name → responseData、assistant 工具调用展开 [tool_call]），末尾附请求参数与工具定义 */
    private static String promptText(ModelRequest request) {
        StringBuilder sb = new StringBuilder();
        SystemMessage system = request.getSystemMessage();
        if (system != null) {
            sb.append("[system]\n").append(textOf(system)).append('\n');
        }
        for (Message message : request.getMessages()) {
            sb.append('[').append(message.getMessageType().name().toLowerCase()).append("]\n")
                    .append(textOf(message)).append('\n');
        }
        sb.append(optionsText(request.getOptions()));
        sb.append(toolsText(request));
        return sb.toString();
    }

    /** 本轮采样/生成参数：AgentLlmNode 传下的 ToolCallingChatOptions，即请求体的 model/temperature 等字段 */
    private static String optionsText(ToolCallingChatOptions options) {
        if (options == null) {
            return "[options] 无\n";
        }
        StringBuilder sb = new StringBuilder("[options] model=").append(options.getModel())
                .append(" temperature=").append(options.getTemperature())
                .append(" topP=").append(options.getTopP())
                .append(" topK=").append(options.getTopK())
                .append(" maxTokens=").append(options.getMaxTokens())
                .append(" frequencyPenalty=").append(options.getFrequencyPenalty())
                .append(" presencePenalty=").append(options.getPresencePenalty());
        if (options.getStopSequences() != null && !options.getStopSequences().isEmpty()) {
            sb.append(" stopSequences=").append(options.getStopSequences());
        }
        sb.append('\n');
        return sb.toString();
    }

    /** 本轮实际下发的工具定义：AgentLlmNode 构造 ModelRequest 时已把去重后的回调放进 options，动态回调兜底 */
    private static String toolsText(ModelRequest request) {
        List<ToolCallback> callbacks = request.getOptions() instanceof ToolCallingChatOptions options
                && options.getToolCallbacks() != null
                ? options.getToolCallbacks()
                : request.getDynamicToolCallbacks();
        if (callbacks == null || callbacks.isEmpty()) {
            return "[tools] 无\n";
        }
        StringBuilder sb = new StringBuilder("[tools] ").append(callbacks.size()).append(" 个\n");
        for (ToolCallback callback : callbacks) {
            ToolDefinition definition = callback.getToolDefinition();
            sb.append("- ").append(definition.name());
            if (definition.description() != null && !definition.description().isBlank()) {
                sb.append('：').append(definition.description());
            }
            if (definition.inputSchema() != null && !definition.inputSchema().isBlank()) {
                sb.append("\n  schema: ").append(definition.inputSchema());
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String textOf(Message message) {
        if (message == null) {
            return "";
        }
        if (message instanceof ToolResponseMessage toolMessage) {
            StringBuilder sb = new StringBuilder();
            for (ToolResponseMessage.ToolResponse response : toolMessage.getResponses()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(response.name()).append(" → ").append(response.responseData());
            }
            return sb.toString();
        }
        // 纯工具调用的 assistant 消息文本为空，展开 [tool_call]（与 Langfuse filter 同格式），否则 dump 里是空段
        if (message instanceof AssistantMessage assistant && !assistant.getToolCalls().isEmpty()) {
            String text = message.getText() != null ? message.getText() : "";
            StringBuilder calls = new StringBuilder();
            for (AssistantMessage.ToolCall call : assistant.getToolCalls()) {
                if (!calls.isEmpty()) {
                    calls.append('\n');
                }
                calls.append("[tool_call] ").append(call.name()).append('(')
                        .append(call.arguments() != null ? call.arguments() : "").append(')');
            }
            return text.isBlank() ? calls.toString() : text + "\n" + calls;
        }
        return message.getText() != null ? message.getText() : "";
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b != null && !b.isBlank() ? b : "unknown";
    }

    @Override
    public String getName() {
        return "UsageRecording";
    }
}
