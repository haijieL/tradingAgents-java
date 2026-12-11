package com.tradingagents.tools.registry;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolRegistrarTest {

    @ToolCatalog(category = "test", online = false,
            dataSource = DataSourceHandling.LOCAL_ONLY, timeout = TimeoutTier.FAST)
    static class SampleToolBean {

        @Tool(description = "样本工具一")
        public String alpha(@ToolParam(description = "代码") String code) {
            return "alpha:" + code;
        }

        @Tool(description = "样本工具二")
        public String beta() {
            return "beta";
        }
    }

    @ToolCatalog(category = "other")
    static class ClashToolBean {

        @Tool(description = "与样本工具一同名的工具")
        public String alpha() {
            return "clash";
        }
    }

    @Test
    void scanRegistersAnnotatedToolMethodsWithClassLevelMetadata() {
        var ctx = new AnnotationConfigApplicationContext();
        ctx.register(SampleToolBean.class, ToolRegistry.class, ToolRegistrar.class);
        ctx.refresh();
        try {
            ToolRegistry registry = ctx.getBean(ToolRegistry.class);

            assertThat(registry.size()).isEqualTo(2);
            assertThat(registry.catalogIds()).containsExactly("alpha", "beta");

            assertThat(registry.resolve("alpha")).hasValueSatisfying(spec -> {
                assertThat(spec.category()).isEqualTo("test");
                assertThat(spec.description()).isEqualTo("样本工具一");
                assertThat(spec.online()).isFalse();
                assertThat(spec.dataSourceHandling()).isEqualTo(DataSourceHandling.LOCAL_ONLY);
                assertThat(spec.timeoutTier()).isEqualTo(TimeoutTier.FAST);
            });
            assertThat(registry.resolve("beta")).hasValueSatisfying(spec ->
                    assertThat(spec.timeoutTier()).isEqualTo(TimeoutTier.FAST));

            assertThat(registry.resolveCallbacks(List.of("beta"))).hasSize(1);
        } finally {
            ctx.close();
        }
    }

    @Test
    void duplicateToolIdAcrossBeansBlocksStartup() {
        var ctx = new AnnotationConfigApplicationContext();
        ctx.register(SampleToolBean.class, ClashToolBean.class, ToolRegistry.class, ToolRegistrar.class);

        assertThatThrownBy(ctx::refresh)
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasMessageContaining("工具 ID 冲突");
    }
}
