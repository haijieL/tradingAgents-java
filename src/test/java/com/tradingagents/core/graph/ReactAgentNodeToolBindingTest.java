package com.tradingagents.core.graph;

import com.tradingagents.agent.tools.ClsTelegraphTool;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.model.ModelClientResolver;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolRegistry;
import com.tradingagents.tools.registry.ToolSpec;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.tool.ToolCallback;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 节点工具绑定规则：tool_keys 驱动 + 结构化节点强制忽略 + 未配置时按 contextType 默认绑定。
 */
class ReactAgentNodeToolBindingTest {

    private final ToolRegistry registry = new ToolRegistry();
    private final GraphRunContext run = new GraphRunContext(event -> {}, new RunMetrics(), null);
    private final ReactAgentNodeFactory factory = new ReactAgentNodeFactory(
            Mockito.mock(ModelClientResolver.class),
            Mockito.mock(AgentModelConfigService.class),
            registry,
            new ClsTelegraphTool(Mockito.mock(ClsTelegraphProvider.class)),
            3);

    ReactAgentNodeToolBindingTest() {
        registry.register(new ToolSpec("getStockMarketDataUnified", "行情", "market",
                true, DataSourceHandling.SELF_CONTAINED, TimeoutTier.NORMAL), fake("getStockMarketDataUnified"));
        registry.register(new ToolSpec("getStockNewsUnified", "个股新闻", "news",
                true, DataSourceHandling.SELF_CONTAINED, TimeoutTier.NORMAL), fake("getStockNewsUnified"));
        registry.register(new ToolSpec("getMacroNews", "宏观快讯", "news",
                true, DataSourceHandling.SELF_CONTAINED, TimeoutTier.NORMAL), fake("getMacroNews"));
    }

    /** 带工具定义的桩执行体（绑定断言要读 definition.name()） */
    private static ToolCallback fake(String id) {
        ToolCallback callback = Mockito.mock(ToolCallback.class);
        org.springframework.ai.tool.definition.ToolDefinition definition =
                Mockito.mock(org.springframework.ai.tool.definition.ToolDefinition.class);
        Mockito.when(callback.getToolDefinition()).thenReturn(definition);
        Mockito.when(definition.name()).thenReturn(id);
        return callback;
    }

    private static PipelineNode node(String contextType, String toolKeys) {
        PipelineNode n = new PipelineNode();
        n.setNodeKey("n1");
        n.setDisplayName("节点");
        n.setContextType(contextType);
        n.setToolKeys(toolKeys);
        return n;
    }

    @Test
    void toolKeysDriveBindingInGivenOrder() {
        ToolCallback[] tools = factory.resolveTools(node("ANALYST_NEWS", "getStockNewsUnified, getMacroNews"), run);
        assertThat(tools).hasSize(2);
        assertThat(tools[0].getToolDefinition().name()).isEqualTo("getStockNewsUnified");
        assertThat(tools[1].getToolDefinition().name()).isEqualTo("getMacroNews");
        assertThat(tools).allSatisfy(t -> assertThat(t).isInstanceOf(ToolCallTelemetry.class));
    }

    @Test
    void unknownToolIdsAreSkippedWithoutFailing() {
        ToolCallback[] tools = factory.resolveTools(node("ANALYST_MARKET", "getStockMarketDataUnified,notYetRegistered"), run);
        assertThat(tools).hasSize(1);
        assertThat(tools[0].getToolDefinition().name()).isEqualTo("getStockMarketDataUnified");
    }

    @Test
    void structuredNodesNeverGetToolsEvenWhenConfigured() {
        assertThat(factory.resolveTools(node("TRADER", "getStockMarketDataUnified"), run)).isEmpty();
        assertThat(factory.resolveTools(node("RISK", "getStockMarketDataUnified"), run)).isEmpty();
        assertThat(factory.resolveTools(node("CIO", "getStockMarketDataUnified"), run)).isEmpty();
    }

    @Test
    void unconfiguredNewsNodeFallsBackToTelegraphTool() {
        ToolCallback[] tools = factory.resolveTools(node("ANALYST_NEWS", null), run);
        assertThat(tools).hasSize(1);
        assertThat(tools[0].getToolDefinition().name()).isEqualTo("getMacroNews");
    }

    @Test
    void unconfiguredOtherNodesGetNoTools() {
        assertThat(factory.resolveTools(node("ANALYST_MARKET", " "), run)).isEmpty();
        assertThat(factory.resolveTools(node("DEBATE", null), run)).isEmpty();
        assertThat(factory.resolveTools(node("DECISION", null), run)).isEmpty();
    }
}
