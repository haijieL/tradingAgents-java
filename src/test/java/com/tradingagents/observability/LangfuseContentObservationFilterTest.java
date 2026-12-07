package com.tradingagents.observability;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingChatOptions;
import org.springframework.ai.tool.function.FunctionToolCallback;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Langfuse 内容捕获契约：gen_ai.tools 带本轮工具定义（Langfuse 无原生映射，落 metadata.attributes），
 * assistant 工具调用请求（文本为空）展开成 [tool_call] 条目进 gen_ai.prompt——
 * 工具信息在 Langfuse 消息流与 metadata 双侧可见（与 UsageRecordingInterceptor DEBUG dump 同步）
 */
class LangfuseContentObservationFilterTest {

    private final LangfuseContentObservationFilter filter = new LangfuseContentObservationFilter();

    private static ChatModelObservationContext context(Prompt prompt) {
        return ChatModelObservationContext.builder()
                .prompt(prompt)
                .provider("openai")
                .streaming(false)
                .build();
    }

    private static String attr(Observation.Context context, String name) {
        KeyValue keyValue = context.getHighCardinalityKeyValue(name);
        return keyValue != null ? keyValue.getValue() : null;
    }

    @Test
    void toolDefinitionsAreExposedAsGenAiToolsAttribute() {
        var callback = FunctionToolCallback.builder("test_tool", (String input) -> "ok")
                .description("测试工具：查行情")
                .inputType(String.class)
                .build();
        Prompt prompt = new Prompt(List.of(new UserMessage("查询 600519")),
                DefaultToolCallingChatOptions.builder().toolCallbacks(List.of(callback)).build());

        Observation.Context context = filter.map(context(prompt));

        String tools = attr(context, "gen_ai.tools");
        assertThat(tools).isNotNull();
        assertThat(tools).contains("\"name\":\"test_tool\"");
        assertThat(tools).contains("测试工具：查行情");
        assertThat(tools).contains("\"input_schema\":");
        // input.value 兜底文本保持纯 prompt，不混入工具定义
        assertThat(attr(context, "input.value")).contains("查询 600519").doesNotContain("test_tool");
    }

    @Test
    void assistantToolCallMessageIsRenderedIntoPromptMessages() {
        Message assistant = AssistantMessage.builder()
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "test_tool",
                        "{\"symbol\":\"600519\"}")))
                .build();
        Prompt prompt = new Prompt(List.of(new UserMessage("查询 600519"), assistant));

        Observation.Context context = filter.map(context(prompt));

        // content 经 escape 后引号变 \"
        assertThat(attr(context, "gen_ai.prompt"))
                .contains("[tool_call] test_tool({\\\"symbol\\\":\\\"600519\\\"})");
        assertThat(attr(context, "input.value")).contains("[tool_call] test_tool({\"symbol\":\"600519\"})");
    }

    @Test
    void pureToolCallCompletionIsExposedNotDropped() {
        var callback = FunctionToolCallback.builder("test_tool", (String input) -> "ok")
                .description("测试工具")
                .inputType(String.class)
                .build();
        Prompt prompt = new Prompt(List.of(new UserMessage("查询 600519")),
                DefaultToolCallingChatOptions.builder().toolCallbacks(List.of(callback)).build());
        AssistantMessage toolCallOutput = AssistantMessage.builder()
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "test_tool",
                        "{\"symbol\":\"600519\"}")))
                .build();
        ChatModelObservationContext observationContext = context(prompt);
        observationContext.setResponse(ChatResponse.builder()
                .generations(List.of(new org.springframework.ai.chat.model.Generation(toolCallOutput)))
                .build());

        Observation.Context context = filter.map(observationContext);

        assertThat(attr(context, "gen_ai.completion"))
                .contains("[tool_call] test_tool({\\\"symbol\\\":\\\"600519\\\"})");
        assertThat(attr(context, "output.value")).contains("[tool_call] test_tool(");
    }

    @Test
    void toolResultMessageIsRenderedIntoPromptMessages() {
        // ToolResponseMessage.getText() 在 2.1 恒为空串，必须走 getResponses() 才能进 gen_ai.prompt
        Message toolResult = ToolResponseMessage.builder()
                .responses(List.of(new ToolResponseMessage.ToolResponse("call-1", "test_tool", "快讯正文内容")))
                .build();
        Prompt prompt = new Prompt(List.of(new UserMessage("查询 600519"), toolResult));

        Observation.Context context = filter.map(context(prompt));

        assertThat(attr(context, "gen_ai.prompt"))
                .contains("\"role\":\"tool\"")
                .contains("test_tool → 快讯正文内容");
        assertThat(attr(context, "input.value")).contains("[tool] test_tool → 快讯正文内容");
    }

    @Test
    void noToolsAttributeWhenOptionsCarryNoCallbacks() {
        Prompt prompt = new Prompt(List.of(new UserMessage("你好")),
                DefaultToolCallingChatOptions.builder().build());

        Observation.Context context = filter.map(context(prompt));

        assertThat(attr(context, "gen_ai.tools")).isNull();
        assertThat(attr(context, "gen_ai.prompt")).isNotNull();
    }

    @Test
    void nonChatModelContextPassesThrough() {
        Observation.Context context = new Observation.Context();
        assertThat(filter.map(context)).isSameAs(context);
    }
}
