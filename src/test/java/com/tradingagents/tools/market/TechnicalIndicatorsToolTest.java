package com.tradingagents.tools.market;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class TechnicalIndicatorsToolTest {

    private EastmoneyDataProvider eastmoney;
    private TechnicalIndicatorsTool tool;

    @BeforeEach
    void setUp() {
        eastmoney = Mockito.mock(EastmoneyDataProvider.class);
        tool = new TechnicalIndicatorsTool(eastmoney);
    }

    /** 30 根持续上行日线（日期升序，收盘价线性递增） */
    private static List<KlineRecord> risingBars() {
        List<KlineRecord> bars = new ArrayList<>();
        LocalDate d = LocalDate.of(2026, 10, 1);
        while (bars.size() < 30) {
            if (d.getDayOfWeek().getValue() <= 5) {
                double close = 10 + bars.size() * 0.1;
                bars.add(new KlineRecord(d,
                        BigDecimal.valueOf(close - 0.05), BigDecimal.valueOf(close + 0.08),
                        BigDecimal.valueOf(close - 0.08), BigDecimal.valueOf(close),
                        1_000_000L, BigDecimal.valueOf(close * 1_000_000),
                        BigDecimal.valueOf(0.1), BigDecimal.valueOf(1.0),
                        BigDecimal.valueOf(0.05), BigDecimal.valueOf(1.2)));
            }
            d = d.plusDays(1);
        }
        return bars;
    }

    @Test
    void emptyBarsReturnsReadableFailure() {
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of());
        String out = tool.get_technical_indicators("000001", "macd", null, null);
        assertThat(out).isEqualTo("❌ 无法获取股票 000001 的历史数据，无法计算技术指标。");
    }

    @Test
    void expandsKdjAndFormatsIndicatorLines() {
        List<KlineRecord> bars = risingBars();
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt(), anyInt())).thenReturn(bars);
        String end = bars.get(bars.size() - 1).tradeDate().toString();
        String start = LocalDate.parse(end).minusDays(365).toString();

        String out = tool.get_technical_indicators("600519.SH", "macd,kdj,rsi_14,boll,boll_ub,boll_lb,unknown_x",
                "2026-10-01", end);

        assertThat(out)
                .startsWith("## 600519.SH 技术指标分析")
                .contains("日期范围: 2026-10-01 至 " + end)
                .contains("### 最新数据 (" + end + ")")
                .contains(String.format("收盘价: %.2f",
                        bars.get(bars.size() - 1).close().doubleValue()))
                .contains("- **macd**: ")
                .contains("  - Signal: ")
                .contains("  - Hist: ")
                .contains("- **kdjk**: ")
                .contains("- **kdjd**: ")
                .contains("- **kdjj**: ")
                .contains("- **rsi_14**: ")
                .contains("  - 状态: ")
                .contains("- **boll**: ")
                .contains("- **boll_ub**: ")
                .contains("- **boll_lb**: ")
                .contains("- unknown_x: 计算失败 (指标暂不支持: unknown_x)");
        // 持续上行序列 MACD 柱恒正，无金叉/死叉分支
        assertThat(out).doesNotContain("信号: 金叉");
        assertThat(out).doesNotContain("信号: 死叉");
        assertThat(out).doesNotContain(start); // 默认 start 不生效（显式传参）
    }

    @Test
    void kdjShorthandUsesDefaultWindowAndSymbolStripped() {
        List<KlineRecord> bars = risingBars();
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt(), anyInt())).thenReturn(bars);
        String out = tool.get_technical_indicators("600519.SH", "kdj", null, null);
        assertThat(out)
                .contains("- **kdjk**: ")
                .contains("- **kdjd**: ")
                .contains("- **kdjj**: ");
        Mockito.verify(eastmoney).fetchKlinesBySecid(Mockito.eq("1.600519"), anyInt(), anyInt(), anyInt());
    }
}
