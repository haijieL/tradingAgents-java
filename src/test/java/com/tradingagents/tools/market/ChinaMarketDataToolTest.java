package com.tradingagents.tools.market;

import com.tradingagents.tools.market.ChinaMarketDataTool.Bar;
import com.tradingagents.tools.market.ChinaMarketDataTool.MaConclusion;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ChinaMarketDataToolTest {

    private static Bar bar(String date, double open, double close, double high, double low, long volume) {
        return new Bar(open, high, low, close, volume, date);
    }

    @Test
    void normalizeTradeDateAndStripSuffix() {
        assertThat(ChinaMarketDataTool.normalizeTradeDate("20251211")).isEqualTo("2025-12-11");
        assertThat(ChinaMarketDataTool.normalizeTradeDate("2025-12-11 10:00")).isEqualTo("2025-12-11");
        assertThat(ChinaMarketDataTool.normalizeTradeDate("2025-12-11")).isEqualTo("2025-12-11");

        assertThat(ChinaMarketDataTool.stripExchangeSuffix("600519.SH")).isEqualTo("600519");
        assertThat(ChinaMarketDataTool.stripExchangeSuffix("000001.sz")).isEqualTo("000001");
        assertThat(ChinaMarketDataTool.stripExchangeSuffix("300750")).isEqualTo("300750");

        assertThat(ChinaMarketDataTool.isChinaA("600519")).isTrue();
        assertThat(ChinaMarketDataTool.isChinaA("600519.SS")).isTrue();
        assertThat(ChinaMarketDataTool.isChinaA("0700.HK")).isFalse();
        assertThat(ChinaMarketDataTool.isChinaA("AAPL")).isFalse();
    }

    @Test
    void tradingStatusMatchesCnBoundaries() {
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(9, 15), DayOfWeek.MONDAY)).isEqualTo("pre_market");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(10, 0), DayOfWeek.MONDAY)).isEqualTo("morning_session");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(11, 30), DayOfWeek.MONDAY)).isEqualTo("morning_session");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(12, 0), DayOfWeek.MONDAY)).isEqualTo("noon_break");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(14, 0), DayOfWeek.MONDAY)).isEqualTo("afternoon_session");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(15, 0), DayOfWeek.MONDAY)).isEqualTo("afternoon_session");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(15, 15), DayOfWeek.MONDAY)).isEqualTo("after_market");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(15, 30), DayOfWeek.MONDAY)).isEqualTo("after_market");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(16, 0), DayOfWeek.MONDAY)).isEqualTo("closed");
        assertThat(ChinaMarketDataTool.tradingStatus(LocalTime.of(10, 0), DayOfWeek.SATURDAY)).isEqualTo("closed");
    }

    @Test
    void tradingReasonCoversCnPhrases() {
        assertThat(ChinaMarketDataTool.tradingReason("pre_market"))
                .isEqualTo("当前处于盘前时段，尚未形成当日日线数据");
        assertThat(ChinaMarketDataTool.tradingReason("afternoon_session"))
                .isEqualTo("当前处于交易时段，当日日线尚未收盘定型");
        assertThat(ChinaMarketDataTool.tradingReason("unknown")).isEqualTo("当前请求日期暂无完整日线数据");
    }

    @Test
    void chinaRsiSeedsFromFirstDiffAndGuardsZeroLoss() {
        // gains/losses 首位 NaN；ewm(com=5, adjust=True) 自首个差分起算
        // avgGain: 1, 5/11, 61/91；avgLoss: 0, 3/11, 15/91 → RSI: NaN, 62.5, 80.2632
        double[] rsi = ChinaMarketDataTool.chinaRsi(new double[]{10, 11, 10.5, 11.5}, 6);
        assertThat(rsi[0]).isNaN();
        assertThat(rsi[1]).isNaN();
        assertThat(rsi[2]).isEqualTo(62.5, within(1e-9));
        assertThat(rsi[3]).isEqualTo(80.26315789473684, within(1e-9));
    }

    @Test
    void maConclusionDirectionAndTurning() {
        // 均线单边上行 → 上行 + 延续上行
        double[] risingClose = {10, 10, 10, 10, 10, 10};
        double[] risingMa = {9.9, 9.92, 9.94, 9.96, 9.98, 10.0};
        MaConclusion up = ChinaMarketDataTool.computeMaConclusion(risingClose, risingMa);
        assertThat(up.direction()).isEqualTo("上行");
        assertThat(up.turningSignal()).isEqualTo("延续上行");
        assertThat(up.sampleSize()).isEqualTo(5);

        // 均线前降后升（末尾样本 prev 差分 ≤0 且 curr 差分 >0）→ 拐头向上
        double[] turnMa = {11.0, 10.8, 10.6, 10.4, 10.3, 10.5};
        MaConclusion turned = ChinaMarketDataTool.computeMaConclusion(risingClose, turnMa);
        assertThat(turned.turningSignal()).isEqualTo("拐头向上");

        // 常数均线 → 走平 + 短期走平
        double[] flat = {10, 10, 10, 10, 10};
        MaConclusion flatC = ChinaMarketDataTool.computeMaConclusion(risingClose, flat);
        assertThat(flatC.direction()).isEqualTo("走平");
        assertThat(flatC.turningSignal()).isEqualTo("短期走平");

        // 单样本 → 样本不足
        MaConclusion insufficient = ChinaMarketDataTool.computeMaConclusion(risingClose, new double[]{10});
        assertThat(insufficient.direction()).isEqualTo("样本不足");
        assertThat(insufficient.slopeAbs()).isNull();
    }

    @Test
    void formatStockDataResponseEmitsCnSections() {
        List<Bar> bars = new ArrayList<>();
        String[] dates = {"2026-12-04", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11"};
        double[] closes = {100.0, 101.5, 100.8, 102.3, 103.1, 102.6};
        double[] opens = {100.5, 101.0, 101.2, 100.9, 102.4, 103.0};
        double[] highs = {101.8, 102.0, 101.6, 103.0, 103.6, 103.2};
        double[] lows = {99.8, 100.6, 100.2, 102.0, 102.2, 102.1};
        long[] vols = {1_234_500, 2_345_600, 3_456_700, 4_567_800, 5_678_900, 6_789_012};
        for (int i = 0; i < dates.length; i++) {
            bars.add(bar(dates[i], opens[i], closes[i], highs[i], lows[i], vols[i]));
        }

        String report = ChinaMarketDataTool.formatStockDataResponse(
                "贵州茅台", bars, "600519", "2026-11-11", "2026-12-11", "2026-12-11");

        assertThat(report)
                .contains("📊 贵州茅台(600519) - 技术分析数据")
                .contains("请求分析日期: 2026-12-11")
                .contains("实际数据日期: 2026-12-11")
                .contains("数据期间: 2026-11-11 至 2026-12-11")
                .contains("数据条数: 6条 (展示最近5个交易日)")
                .contains("💰 最新价格: ¥102.60")
                .contains("📈 涨跌额: -0.50 (-0.48%)")
                .contains("📊 移动平均线 (MA):")
                .contains("📐 均线方向结论（工具端确定性计算）:")
                .contains("🧾 MACHINE_READABLE_MA_CONCLUSIONS:")
                .contains("📈 MACD指标:")
                .contains("MACD交叉识别: ")
                .contains("🧾 MACHINE_READABLE_MACD_CONCLUSIONS:")
                .contains("📉 RSI指标 (同花顺风格):")
                .contains("📊 布林带 (BOLL):")
                .contains("价格位置: ")
                .contains("📊 价格统计 (最近5个交易日):")
                .contains("最高价: ¥103.60")
                .contains("最低价: ¥100.20")
                .contains("平均价: ¥")
                .contains("最近5日成交量明细:")
                .contains("2026-12-11: 6,789,012股")
                .contains("平均成交量: ");

        // 请求日 = 最新 bar 日 → 无日期说明行
        assertThat(report).doesNotContain("日期说明:");
    }

    @Test
    void formatStockDataResponseAddsDateNoteWhenRequestBehindLatest() {
        List<Bar> bars = new ArrayList<>();
        String[] dates = {"2026-12-08", "2026-12-09"};
        double[] closes = {10.0, 10.5};
        for (int i = 0; i < dates.length; i++) {
            bars.add(bar(dates[i], closes[i], closes[i], closes[i] + 0.5, closes[i] - 0.5, 100_000));
        }

        String report = ChinaMarketDataTool.formatStockDataResponse(
                "平安银行", bars, "000001", "2026-12-10", "2026-12-10", "2026-12-10");

        assertThat(report)
                .contains("实际数据日期: 2026-12-09")
                .contains("日期说明: 请求分析日期 2026-12-10 暂无完整日线数据，以下价格与技术指标以 2026-12-09 为准")
                .contains("数据条数: 2条 (展示最近5个交易日)");
    }

    @Test
    void maLinesMarkPricePositionAgainstAverages() {
        List<Bar> bars = new ArrayList<>();
        // 收盘价逐日递增，最新收盘 > 全部滚动均值（含 min_periods=1 的 MA60）
        for (int i = 0; i < 8; i++) {
            bars.add(bar(String.format("2026-12-%02d", i + 1), 100 + i, 100 + i, 101 + i, 99 + i, 1000));
        }
        String report = ChinaMarketDataTool.formatStockDataResponse(
                "测试股", bars, "600001", "2026-12-01", "2026-12-08", "2026-12-08");

        assertThat(report)
                .contains(" (价格在MA5上方 ↑)")
                .contains(" (价格在MA60上方 ↑)");
    }
}
