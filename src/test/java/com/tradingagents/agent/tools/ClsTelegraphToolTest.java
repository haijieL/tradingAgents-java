package com.tradingagents.agent.tools;

import com.tradingagents.data.provider.ClsTelegraphProvider;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

class ClsTelegraphToolTest {

    @Test
    void macroNewsPassesThroughProviderContext() {
        ClsTelegraphProvider provider = Mockito.mock(ClsTelegraphProvider.class);
        ClsTelegraphTool tool = new ClsTelegraphTool(provider);
        when(provider.buildMacroNewsContext()).thenReturn("=== 财联社24小时快讯 (宏观大势) ===\n快讯正文");
        assertThat(tool.get_macro_news())
                .startsWith("=== 财联社24小时快讯 (宏观大势) ===")
                .endsWith("快讯正文");
    }

    @Test
    void macroNewsDegradesWhenProviderEmpty() {
        ClsTelegraphProvider provider = Mockito.mock(ClsTelegraphProvider.class);
        ClsTelegraphTool tool = new ClsTelegraphTool(provider);
        when(provider.buildMacroNewsContext()).thenReturn(null);
        assertThat(tool.get_macro_news()).isEqualTo("⚠️ 暂无宏观快讯数据（数据源暂不可用）");
    }
}
