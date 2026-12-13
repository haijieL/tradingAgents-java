package com.tradingagents.core.graph;

import com.tradingagents.core.event.GraphEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工具调用遥测：通道绑定时发 NODE_TOOL_CALL 事件并打日志，未绑定时只透传执行。
 */
class ToolCallTelemetryTest {

    private final List<GraphEvent> emitted = new ArrayList<>();
    private final GraphRunContext run = new GraphRunContext(emitted::add, new RunMetrics(), null);

    @AfterEach
    void tearDown() {
        ToolCallChannel.clear();
    }

    /** 固定返回值的桩执行体（记录收到的入参） */
    private static ToolCallback stub(String name, String result) {
        ToolCallback callback = Mockito.mock(ToolCallback.class);
        ToolDefinition definition = Mockito.mock(ToolDefinition.class);
        Mockito.when(callback.getToolDefinition()).thenReturn(definition);
        Mockito.when(definition.name()).thenReturn(name);
        Mockito.when(callback.call(Mockito.anyString())).thenReturn(result);
        Mockito.when(callback.call(Mockito.anyString(), Mockito.any())).thenReturn(result);
        return callback;
    }

    @Test
    void boundChannelEmitsToolCallEventAndLogs() {
        ToolCallChannel.bind(run);
        ToolCallTelemetry telemetry = new ToolCallTelemetry(stub("getStockNewsUnified", "新闻结果"), "news_analyst");

        String out = telemetry.call("{\"keyword\":\"茅台\"}");

        assertThat(out).isEqualTo("新闻结果");
        assertThat(emitted).hasSize(1);
        GraphEvent event = emitted.get(0);
        assertThat(event.type()).isEqualTo(GraphEvent.EventType.NODE_TOOL_CALL);
        assertThat(event.nodeId()).isEqualTo("news_analyst");
        assertThat(event.nodeName()).isEqualTo("getStockNewsUnified");
        assertThat(event.data())
                .contains("\"tool\":\"getStockNewsUnified\"")
                .contains("\"durationMs\":")
                .contains("\"resultChars\":4");
    }

    @Test
    void unboundChannelStillExecutesWithoutEvent() {
        ToolCallTelemetry telemetry = new ToolCallTelemetry(stub("getMarketBreadth", "宽度数据"), "social_analyst");

        String out = telemetry.call("{}");

        assertThat(out).isEqualTo("宽度数据");
        assertThat(emitted).isEmpty();
    }

    @Test
    void toolContextOverloadDelegatesAndEmits() {
        ToolCallChannel.bind(run);
        ToolCallTelemetry telemetry = new ToolCallTelemetry(stub("getMacroNews", "快讯"), "news_analyst");

        String out = telemetry.call("{}", new ToolContext(java.util.Map.of()));

        assertThat(out).isEqualTo("快讯");
        assertThat(emitted).hasSize(1);
        assertThat(emitted.get(0).nodeName()).isEqualTo("getMacroNews");
    }

    @Test
    void definitionAndMetadataDelegateToInner() {
        ToolCallback inner = stub("getSectorData", "板块");
        ToolCallTelemetry telemetry = new ToolCallTelemetry(inner, "social_analyst");

        assertThat(telemetry.getToolDefinition()).isSameAs(inner.getToolDefinition());
        assertThat(telemetry.getToolDefinition().name()).isEqualTo("getSectorData");
    }
}
