package com.tradingagents.tools.registry;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ToolRegistryTest {

    private static ToolSpec spec(String toolId, String category) {
        return new ToolSpec(toolId, "描述-" + toolId, category, true,
                DataSourceHandling.SELF_CONTAINED, TimeoutTier.NORMAL);
    }

    @Test
    void resolveReturnsRegisteredSpec() {
        ToolRegistry registry = new ToolRegistry();
        var callback = mock(ToolCallback.class);
        registry.register(spec("fetchTelegraphs", "news"), callback);

        assertThat(registry.resolve("fetchTelegraphs")).hasValueSatisfying(
                s -> assertThat(s.category()).isEqualTo("news"));
        assertThat(registry.resolve("missing")).isEmpty();
    }

    @Test
    void catalogSortedByCategoryThenToolId() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(spec("queryKline", "market"), mock(ToolCallback.class));
        registry.register(spec("searchNews", "news"), mock(ToolCallback.class));
        registry.register(spec("alpha", "market"), mock(ToolCallback.class));

        assertThat(registry.catalogIds()).containsExactly("alpha", "queryKline", "searchNews");
        assertThat(registry.size()).isEqualTo(3);
    }

    @Test
    void resolveAllSkipsUnregisteredIdsAndKeepsInputOrder() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(spec("t1", "market"), mock(ToolCallback.class));
        registry.register(spec("t2", "news"), mock(ToolCallback.class));

        assertThat(registry.resolveAll(List.of("t2", "ghost", "t1")))
                .extracting(ToolSpec::toolId)
                .containsExactly("t2", "t1");
    }

    @Test
    void resolveCallbacksPreservesInputOrder() {
        ToolRegistry registry = new ToolRegistry();
        var cb1 = mock(ToolCallback.class);
        var cb2 = mock(ToolCallback.class);
        registry.register(spec("t1", "market"), cb1);
        registry.register(spec("t2", "news"), cb2);

        assertThat(registry.resolveCallbacks(List.of("t2", "t1"))).containsExactly(cb2, cb1);
        assertThat(registry.resolveCallbacks(List.of("ghost"))).isEmpty();
    }

    @Test
    void duplicateToolIdRejected() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(spec("same", "news"), mock(ToolCallback.class));

        assertThatThrownBy(() -> registry.register(spec("same", "market"), mock(ToolCallback.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("工具 ID 冲突");
    }
}
