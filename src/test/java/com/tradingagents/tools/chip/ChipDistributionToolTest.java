package com.tradingagents.tools.chip;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class ChipDistributionToolTest {

    private EastmoneyDataProvider eastmoney;
    private ChipDistributionTool tool;

    private static KlineRecord bar(LocalDate date, double open, double close,
                                   double high, double low, double hsl) {
        return new KlineRecord(date,
                BigDecimal.valueOf(open), BigDecimal.valueOf(high), BigDecimal.valueOf(low),
                BigDecimal.valueOf(close), 1_000_000L, BigDecimal.valueOf(close * 1_000_000),
                BigDecimal.valueOf(1.0), BigDecimal.valueOf(1.0),
                BigDecimal.valueOf(0.1), BigDecimal.valueOf(hsl));
    }

    @BeforeEach
    void setUp() {
        eastmoney = Mockito.mock(EastmoneyDataProvider.class);
        tool = new ChipDistributionTool(eastmoney);
    }

    @Test
    void emptyBarsReturnsReadableFailure() {
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of());
        String out = tool.get_chip_distribution("000001", "2026-12-10");
        assertThat(out)
                .startsWith("❌ 无法获取 000001 的筹码分布数据（2026-12-10）。")
                .contains("可能原因：数据源不可用、该日期非交易日或股票代码不正确。");
    }

    @Test
    void reportMatchesCnTemplateWithComputedMetrics() {
        // 与 ChipCalculatorTest 黄金用例同一组 K 线
        double[][] rows = {
                {10.0, 10.5, 10.8, 9.9, 2.5},
                {10.5, 10.2, 10.6, 10.0, 1.8},
                {10.2, 10.9, 11.0, 10.1, 3.2},
                {11.0, 11.0, 11.0, 11.0, 0.9},
                {11.0, 10.5, 11.2, 10.4, 2.2},
                {10.5, 10.3, 10.6, 10.2, 0.0},
                {10.3, 10.8, 10.9, 10.25, 1.5},
                {10.8, 11.4, 11.5, 10.7, 2.8},
                {11.4, 11.1, 11.6, 11.0, 1.1},
                {11.1, 11.8, 12.0, 11.05, 3.5},
                {11.8, 11.45, 11.9, 11.3, 1.9},
                {11.45, 11.9, 12.1, 11.4, 2.6},
        };
        java.util.List<KlineRecord> bars = new java.util.ArrayList<>();
        for (int i = 0; i < rows.length; i++) {
            bars.add(bar(LocalDate.of(2026, 12, 1).plusDays(i),
                    rows[i][0], rows[i][1], rows[i][2], rows[i][3], rows[i][4]));
        }
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt(), anyInt())).thenReturn(bars);

        ChipCalculator.ChipMetrics m = ChipCalculator.compute(bars, 11);
        String out = tool.get_chip_distribution("600519.SH", "2026-12-12");

        assertThat(out).startsWith("## 📊 筹码分布分析 - 600519 (2026-12-12)");
        assertThat(out).contains("**数据来源**: eastmoney");
        assertThat(out).contains(String.format(Locale.US,
                "- **获利比例**: %.1f%%（当前价格下持有浮盈的筹码占比）", m.benefitPart() * 100));
        assertThat(out).contains(String.format(Locale.US, "- **平均成本**: %.2f 元", m.avgCost()));
        assertThat(out).contains(String.format(Locale.US, "| 90%%筹码 | %.2f 元 | %.2f 元 | %.4f |",
                m.cost90Low(), m.cost90High(), m.concentration90()));
        assertThat(out).contains(String.format(Locale.US, "| 70%%筹码 | %.2f 元 | %.2f 元 | %.4f |",
                m.cost70Low(), m.cost70High(), m.concentration70()));
        assertThat(out).contains("### 筹码分析说明");
        assertThat(out).endsWith("- 90%筹码范围表示全市场90%的持仓者的成本区间\n");
    }

    @Test
    void unknownDateFallsBackToLatestBar() {
        List<KlineRecord> bars = List.of(
                bar(LocalDate.of(2026, 12, 9), 10.0, 10.5, 10.8, 9.9, 2.5),
                bar(LocalDate.of(2026, 12, 10), 10.5, 11.0, 11.2, 10.4, 2.0));
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt(), anyInt())).thenReturn(bars);
        String out = tool.get_chip_distribution("000001", "2026-01-01");
        assertThat(out).startsWith("## 📊 筹码分布分析 - 000001 (2026-12-10)");
    }
}
