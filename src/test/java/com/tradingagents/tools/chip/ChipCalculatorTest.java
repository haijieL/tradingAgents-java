package com.tradingagents.tools.chip;

import com.tradingagents.data.dto.KlineRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 黄金用例数值来自原 JS（akshare stock_cyq_em 内嵌 CYQCalculator）在 node 中的实跑输出，
 * 用于锁定移植的逐位一致性（含一字板/零换手/分位截断等分支）。
 */
class ChipCalculatorTest {

    private static final double[][] BARS = {
            // open, close, high, low, hsl
            {10.0, 10.5, 10.8, 9.9, 2.5},
            {10.5, 10.2, 10.6, 10.0, 1.8},
            {10.2, 10.9, 11.0, 10.1, 3.2},
            {11.0, 11.0, 11.0, 11.0, 0.9},   // 一字板
            {11.0, 10.5, 11.2, 10.4, 2.2},
            {10.5, 10.3, 10.6, 10.2, 0.0},   // 零换手
            {10.3, 10.8, 10.9, 10.25, 1.5},
            {10.8, 11.4, 11.5, 10.7, 2.8},
            {11.4, 11.1, 11.6, 11.0, 1.1},
            {11.1, 11.8, 12.0, 11.05, 3.5},
            {11.8, 11.45, 11.9, 11.3, 1.9},
            {11.45, 11.9, 12.1, 11.4, 2.6},
    };

    private static List<KlineRecord> bars() {
        List<KlineRecord> out = new java.util.ArrayList<>();
        for (int i = 0; i < BARS.length; i++) {
            double[] row = BARS[i];
            out.add(new KlineRecord(LocalDate.of(2026, 12, 1).plusDays(i),
                    BigDecimal.valueOf(row[0]), BigDecimal.valueOf(row[2]),
                    BigDecimal.valueOf(row[3]), BigDecimal.valueOf(row[1]),
                    1_000_000L, BigDecimal.valueOf(row[1] * 1_000_000),
                    BigDecimal.valueOf(1.0), BigDecimal.valueOf(1.0),
                    BigDecimal.valueOf(0.1), BigDecimal.valueOf(row[4])));
        }
        return out;
    }

    @Test
    void matchesOriginalJsAtMidSeries() {
        ChipCalculator.ChipMetrics m = ChipCalculator.compute(bars(), 5);
        assertThat(m.benefitPart()).isCloseTo(0.21875807095523186, within(1e-12));
        assertThat(m.avgCost()).isCloseTo(10.52, within(1e-9));
        assertThat(m.cost90Low()).isCloseTo(10.13, within(1e-9));
        assertThat(m.cost90High()).isCloseTo(10.99, within(1e-9));
        assertThat(m.concentration90()).isCloseTo(0.04071969696969694, within(1e-12));
        assertThat(m.cost70Low()).isCloseTo(10.25, within(1e-9));
        assertThat(m.cost70High()).isCloseTo(10.87, within(1e-9));
        assertThat(m.concentration70()).isCloseTo(0.029356060606060653, within(1e-12));
    }

    @Test
    void matchesOriginalJsAtLastBar() {
        ChipCalculator.ChipMetrics m = ChipCalculator.compute(bars(), 11);
        assertThat(m.benefitPart()).isCloseTo(0.9793103908362407, within(1e-12));
        assertThat(m.avgCost()).isCloseTo(11.01, within(1e-9));
        assertThat(m.cost90Low()).isCloseTo(10.22, within(1e-9));
        assertThat(m.cost90High()).isCloseTo(11.82, within(1e-9));
        assertThat(m.concentration90()).isCloseTo(0.07233757535164094, within(1e-12));
        assertThat(m.cost70Low()).isCloseTo(10.40, within(1e-9));
        assertThat(m.cost70High()).isCloseTo(11.66, within(1e-9));
        assertThat(m.concentration70()).isCloseTo(0.0568942436412316, within(1e-12));
    }
}
