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
            String text = message.getText();
            if (text == null || text.isBlank()) {
                continue;
            }
            if (json.length() > 1) {
                json.append(',');
            }
            json.append("{\"role\":\"").append(roleOf(message)).append("\",\"content\":\"")
                    .append(escape(text)).append("\"}");
            plain.append('[').append(roleOf(message)).append("] ").append(text).append("\n\n");
        }
        if (json.length() <= 1) {
            return;
        }
        json.append(']');
        context.addHighCardinalityKeyValue(KeyValue.of("gen_ai.prompt", truncate(json.toString())));
        context.addHighCardinalityKeyValue(KeyValue.of("input.value", truncate(plain.toString())));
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
            if (text == null || text.isBlank()) {
                continue;
            }
            if (json.length() > 1) {
                json.append(',');
            }
            json.append("{\"role\":\"assistant\",\"content\":\"").append(escape(text)).append("\"}");
            plain.append(text).append("\n\n");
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
