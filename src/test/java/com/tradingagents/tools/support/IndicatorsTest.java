package com.tradingagents.tools.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class IndicatorsTest {

    private static void assertNan(double v) {
        assertThat(v).isNaN();
    }

    @Test
    void emaAdjustFalseSeedsWithFirstSample() {
        double[] out = Indicators.ema(new double[]{1, 2, 3, 4}, 3);
        // α = 2/(3+1) = 0.5；y0=1 → y1=1.5 → y2=2.25 → y3=3.125
        assertThat(out).containsExactly(1.0, 1.5, 2.25, 3.125);
    }

    @Test
    void macdOfConstantSeriesIsAllZero() {
        double[] closes = new double[30];
        java.util.Arrays.fill(closes, 10.0);
        var macd = Indicators.macd(closes);
        for (int i = 0; i < 30; i++) {
            assertThat(macd.dif()[i]).isZero();
            assertThat(macd.dea()[i]).isZero();
            assertThat(macd.hist()[i]).isZero();
        }
    }

    @Test
    void wilderRsiGoldenCase() {
        // 涨跌序列 +1, −0.5, +1, +0.5；period=3
        // 种子: avgGain=2/3, avgLoss=1/6 → RS=4 → RSI=80；下一步 RS=5.5 → RSI≈84.6154
        double[] rsi = Indicators.wilderRsi(new double[]{10, 11, 10.5, 11.5, 12}, 3);
        assertNan(rsi[0]);
        assertNan(rsi[1]);
        assertNan(rsi[2]);
        assertThat(rsi[3]).isEqualTo(80.0, within(1e-9));
        assertThat(rsi[4]).isEqualTo(84.6153846153846, within(1e-9));
    }

    @Test
    void wilderRsiExtremeAndFlatCases() {
        double[] rising = new double[16];
        for (int i = 0; i < 16; i++) {
            rising[i] = i;
        }
        double[] rsiUp = Indicators.wilderRsi(rising, 14);
        assertThat(rsiUp[14]).isEqualTo(100.0, within(1e-9));

        double[] falling = new double[16];
        for (int i = 0; i < 16; i++) {
            falling[i] = -i;
        }
        double[] rsiDown = Indicators.wilderRsi(falling, 14);
        assertThat(rsiDown[14]).isEqualTo(0.0, within(1e-9));

        double[] flat = new double[16];
        java.util.Arrays.fill(flat, 10.0);
        double[] rsiFlat = Indicators.wilderRsi(flat, 14);
        assertNan(rsiFlat[14]);
    }

    @Test
    void stockstatsRsiGoldenCase() {
        // ewm(alpha=1/3, adjust=False) 自 index 1 起有效
        // 递推 avgGain: 1, 2/3, 7/9, 37/54；avgLoss: 0, 1/6, 1/9, 2/27
        double[] rsi = Indicators.stockstatsRsi(new double[]{10, 11, 10.5, 11.5, 12}, 3);
        assertNan(rsi[0]);
        assertThat(rsi[1]).isEqualTo(100.0, within(1e-9));
        assertThat(rsi[2]).isEqualTo(80.0, within(1e-9));
        assertThat(rsi[3]).isEqualTo(87.5, within(1e-9));
        assertThat(rsi[4]).isEqualTo(90.2439024390244, within(1e-9));
    }

    @Test
    void kdjGoldenCase() {
        // 10 根 bar，high=20/low=10；index8 close=15 → RSV=50（K/D/J 种子=50），
        // index9 close=20 → RSV=100 → K=200/3, D=500/9, J=800/9
        double[] highs = new double[10];
        double[] lows = new double[10];
        double[] closes = new double[10];
        java.util.Arrays.fill(highs, 20.0);
        java.util.Arrays.fill(lows, 10.0);
        java.util.Arrays.fill(closes, 15.0);
        closes[9] = 20.0;

        var kdj = Indicators.kdj(highs, lows, closes);
        for (int i = 0; i < 8; i++) {
            assertNan(kdj.k()[i]);
            assertNan(kdj.d()[i]);
            assertNan(kdj.j()[i]);
        }
        assertThat(kdj.k()[8]).isEqualTo(50.0, within(1e-9));
        assertThat(kdj.d()[8]).isEqualTo(50.0, within(1e-9));
        assertThat(kdj.j()[8]).isEqualTo(50.0, within(1e-9));
        assertThat(kdj.k()[9]).isEqualTo(200.0 / 3, within(1e-9));
        assertThat(kdj.d()[9]).isEqualTo(500.0 / 9, within(1e-9));
        assertThat(kdj.j()[9]).isEqualTo(800.0 / 9, within(1e-9));
    }

    @Test
    void bollGoldenCase() {
        // window=4, k=2：index3 均值2.5 样本标准差 sqrt(5/3)；index4 均值3.5 同标准差
        var boll = Indicators.boll(new double[]{1, 2, 3, 4, 5}, 4, 2);
        for (int i = 0; i < 3; i++) {
            assertNan(boll.mid()[i]);
            assertNan(boll.upper()[i]);
            assertNan(boll.lower()[i]);
        }
        double std = Math.sqrt(5.0 / 3);
        assertThat(boll.mid()[3]).isEqualTo(2.5, within(1e-9));
        assertThat(boll.upper()[3]).isEqualTo(2.5 + 2 * std, within(1e-9));
        assertThat(boll.lower()[3]).isEqualTo(2.5 - 2 * std, within(1e-9));
        assertThat(boll.mid()[4]).isEqualTo(3.5, within(1e-9));
        assertThat(boll.upper()[4]).isEqualTo(3.5 + 2 * std, within(1e-9));
        assertThat(boll.lower()[4]).isEqualTo(3.5 - 2 * std, within(1e-9));
    }

    @Test
    void rollingMeanAndLastMean() {
        double[] means = Indicators.rollingMean(new double[]{1, 2, 3, 4, 5}, 4);
        assertNan(means[2]);
        assertThat(means[3]).isEqualTo(2.5, within(1e-9));
        assertThat(means[4]).isEqualTo(3.5, within(1e-9));

        assertThat(Indicators.lastMean(new double[]{10, 20, 30, 40}, 2)).isEqualTo(35.0, within(1e-9));
        assertThat(Indicators.lastMean(new double[]{10, 20, 30, 40}, 10)).isEqualTo(25.0, within(1e-9));
        assertThat(Indicators.lastMean(new double[]{}, 10)).isNaN();
    }
}
