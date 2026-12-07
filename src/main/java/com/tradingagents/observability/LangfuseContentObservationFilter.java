package com.tradingagents.observability;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Langfuse 试点：把 Spring AI ChatModel 观测的请求/响应内容以 GenAI 语义约定属性补写进 span。
 *
 * Spring AI 2.1 的 log-prompt 只产出私有事件 gen_ai.content.prompt，Langfuse 不映射该事件名，
 * 导致 generation 在 UI 上无 input/output。本 filter 在观测 stop 时从 ChatModelObservationContext
 * 取完整 Prompt 与 ChatResponse，按 Langfuse 认的两种约定补属性：
 * - gen_ai.prompt / gen_ai.completion：Traceloop 风格 JSON 数组（Langfuse 渲染成结构化 messages）
 * - input.value / output.value：OpenInference 风格纯文本兜底
 * 另补 gen_ai.tools（本轮工具定义 JSON）：Langfuse 无原生映射，落入观测 metadata.attributes 在 UI 可见。
 * 纯工具调用的消息（文本常为空）展开成 [tool_call] 条目：prompt 侧让消息流看到上一轮调了什么，
 * completion 侧让本轮输出看到模型发起了什么调用——与下一轮 prompt 里的 tool 角色结果正好配对。
 * 工具结果消息（role=tool）走 getResponses() 取内容——2.1 的 getText() 对 ToolResponseMessage 恒为空串。
 */
@Component
public class LangfuseContentObservationFilter implements ObservationFilter {
    private static final Logger log = LoggerFactory.getLogger(LangfuseContentObservationFilter.class);

    /** 单属性长度上限，防止超长上下文撑爆 OTLP 载荷（Langfuse 侧单属性亦有上限） */
    private static final int MAX_ATTR_LENGTH = 32_000;

    @Override
    public Observation.Context map(Observation.Context context) {
        if (!(context instanceof ChatModelObservationContext chatContext)) {
            return context;
        }
        try {
            appendPromptAttributes(chatContext);
            appendCompletionAttributes(chatContext);
            appendToolAttributes(chatContext);
        } catch (Exception e) {
            // 内容捕获失败不影响主链路
            log.debug("Langfuse content capture skipped: {}", e.getMessage());
        }
        return context;
    }

    private void appendPromptAttributes(ChatModelObservationContext context) {
        Prompt prompt = context.getRequest();
        if (prompt == null || prompt.getInstructions() == null) {
            return;
        }
        List<Message> messages = prompt.getInstructions();
        StringBuilder json = new StringBuilder("[");
        StringBuilder plain = new StringBuilder();
        for (Message message : messages) {
            // ToolResponseMessage.getText() 在 2.1 恒为空串（内容装在 ToolResultPart 里，joinText 只拼顶层 TextPart），
            // 必须走 getResponses()，否则工具结果被空串判断整体跳过
            String text = textOf(message);
            String toolCalls = message instanceof AssistantMessage assistant && !assistant.getToolCalls().isEmpty()
                    ? toolCallsText(assistant.getToolCalls()) : "";
            boolean textBlank = text == null || text.isBlank();
            if (textBlank && toolCalls.isEmpty()) {
                continue;
            }
            String content = textBlank ? toolCalls
                    : toolCalls.isEmpty() ? text : text + "\n" + toolCalls;
            if (json.length() > 1) {
                json.append(',');
            }
            json.append("{\"role\":\"").append(roleOf(message)).append("\",\"content\":\"")
                    .append(escape(content)).append("\"}");
            plain.append('[').append(roleOf(message)).append("] ").append(content).append("\n\n");
        }
        if (json.length() <= 1) {
            return;
        }
        json.append(']');
        context.addHighCardinalityKeyValue(KeyValue.of("gen_ai.prompt", truncate(json.toString())));
        context.addHighCardinalityKeyValue(KeyValue.of("input.value", truncate(plain.toString())));
    }

    /** 本轮下发给模型的工具定义清单（advisor 合并后的 options 携带全部回调，含结构化输出的内置工具） */
    private void appendToolAttributes(ChatModelObservationContext context) {
        Prompt prompt = context.getRequest();
        if (prompt == null || !(prompt.getOptions() instanceof ToolCallingChatOptions options)) {
            return;
        }
        List<ToolCallback> callbacks = options.getToolCallbacks();
        if (callbacks == null || callbacks.isEmpty()) {
            return;
        }
        StringBuilder json = new StringBuilder("[");
        for (ToolCallback callback : callbacks) {
            ToolDefinition definition = callback.getToolDefinition();
            if (json.length() > 1) {
                json.append(',');
            }
            json.append("{\"name\":\"").append(escape(definition.name())).append('"');
            if (definition.description() != null && !definition.description().isBlank()) {
                json.append(",\"description\":\"").append(escape(definition.description())).append('"');
            }
            if (definition.inputSchema() != null && !definition.inputSchema().isBlank()) {
                json.append(",\"input_schema\":").append(definition.inputSchema());
            }
            json.append('}');
        }
        json.append(']');
        context.addHighCardinalityKeyValue(KeyValue.of("gen_ai.tools", truncate(json.toString())));
    }

    /** assistant 工具调用请求展开为 name(arguments)，与 ToolResponseMessage 的 name → responseData 对应 */
    private static String toolCallsText(List<AssistantMessage.ToolCall> toolCalls) {
        StringBuilder sb = new StringBuilder();
        for (AssistantMessage.ToolCall call : toolCalls) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append("[tool_call] ").append(call.name()).append('(')
                    .append(call.arguments() != null ? call.arguments() : "").append(')');
        }
        return sb.toString();
    }

    /** 与 UsageRecordingInterceptor.textOf 同法：ToolResponseMessage 必须走 getResponses()，getText() 在 2.1 恒为空串 */
    private static String textOf(Message message) {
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
        return message.getText() != null ? message.getText() : "";
    }

    private void appendCompletionAttributes(ChatModelObservationContext context) {
        ChatResponse response = context.getResponse();
        if (response == null || response.getResults() == null) {
            return;
        }
        StringBuilder json = new StringBuilder("[");
        StringBuilder plain = new StringBuilder();
        for (var generation : response.getResults()) {
            if (!(generation.getOutput() instanceof AssistantMessage assistant)) {
                continue;
            }
            String text = assistant.getText();
            // 纯工具调用的输出文本常为空：展开 [tool_call] 让 Langfuse 看到本轮让模型做了什么调用
            String toolCalls = assistant.getToolCalls().isEmpty() ? "" : toolCallsText(assistant.getToolCalls());
            boolean textBlank = text == null || text.isBlank();
            if (textBlank && toolCalls.isEmpty()) {
                continue;
            }
            String content = textBlank ? toolCalls : toolCalls.isEmpty() ? text : text + "\n" + toolCalls;
            if (json.length() > 1) {
                json.append(',');
            }
            json.append("{\"role\":\"assistant\",\"content\":\"").append(escape(content)).append("\"}");
            plain.append(content).append("\n\n");
        }
        if (json.length() <= 1) {
            return;
        }
        json.append(']');
        context.addHighCardinalityKeyValue(KeyValue.of("gen_ai.completion", truncate(json.toString())));
        context.addHighCardinalityKeyValue(KeyValue.of("output.value", truncate(plain.toString())));
    }

    private String roleOf(Message message) {
        if (message instanceof SystemMessage) {
            return "system";
        }
        if (message instanceof UserMessage) {
            return "user";
        }
        if (message instanceof AssistantMessage) {
            return "assistant";
        }
        if (message instanceof ToolResponseMessage) {
            return "tool";
        }
        return message.getMessageType().name().toLowerCase();
    }

    private String truncate(String value) {
        return value.length() <= MAX_ATTR_LENGTH ? value : value.substring(0, MAX_ATTR_LENGTH) + "…(截断)";
    }

    private String escape(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
