package com.tradingagents.tools.fundflow;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyBreadthProvider;
import com.tradingagents.data.provider.EastmoneyLimitPoolProvider;
import com.tradingagents.data.provider.EastmoneyNorthFlowProvider;
import com.tradingagents.data.provider.ExchangeMarginProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.tools.support.TradingDayResolver;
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

class FundFlowToolsTest {

    private TradingDayResolver resolver;
    private TencentDataProvider tencent;
    private EastmoneyNorthFlowProvider north;
    private ExchangeMarginProvider margin;
    private EastmoneyLimitPoolProvider pools;
    private EastmoneyBreadthProvider breadth;
    private FundFlowTools tools;

    private static final String EFFECTIVE = "2026-12-10";

    @BeforeEach
    void setUp() {
        resolver = Mockito.mock(TradingDayResolver.class);
        tencent = Mockito.mock(TencentDataProvider.class);
        north = Mockito.mock(EastmoneyNorthFlowProvider.class);
        margin = Mockito.mock(ExchangeMarginProvider.class);
        pools = Mockito.mock(EastmoneyLimitPoolProvider.class);
        breadth = Mockito.mock(EastmoneyBreadthProvider.class);
        tools = new FundFlowTools(resolver, tencent, north, margin, pools, breadth);
    }

    private void resolveTo(String requested, String effective) {
        when(resolver.resolve(anyString())).thenReturn(new TradingDayResolver.Resolution(
                LocalDate.parse(requested), LocalDate.parse(effective), effective));
    }

    private static KlineRecord bar(LocalDate date) {
        return new KlineRecord(date,
                BigDecimal.valueOf(3000), BigDecimal.valueOf(3010), BigDecimal.valueOf(2990),
                BigDecimal.valueOf(3000), 1_000_000L, BigDecimal.valueOf(3.0e9),
                BigDecimal.valueOf(0.5), BigDecimal.valueOf(1.0),
                BigDecimal.valueOf(0.5), BigDecimal.valueOf(1.0));
    }

    /** 窗口内 5 个交易日：12-10/09/08/07/04 */
    private void stubCalendar(LocalDate end, int weekdays) {
        List<LocalDate> dates = new ArrayList<>();
        LocalDate d = end;
        while (dates.size() < weekdays) {
            if (d.getDayOfWeek().getValue() <= 5) {
                dates.add(d);
            }
            d = d.minusDays(1);
        }
        List<KlineRecord> bars = dates.stream().map(FundFlowToolsTest::bar).toList();
        when(tencent.fetchKlineDataBySecid(Mockito.eq("sh000001"), anyInt(), anyInt()))
                .thenReturn(bars);
    }

    private static ExchangeMarginProvider.MarginRow row(LocalDate date, String exchange,
                                                        double rzyeYi, double rqyeYi, double rzrqYi) {
        return new ExchangeMarginProvider.MarginRow(date, exchange,
                rzyeYi * 1e8, rqyeYi * 1e8, rzrqYi * 1e8);
    }

    // ===== 北向 =====

    @Test
    void northFlowEmitsDegradationWhenSnapshotUnavailable() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        when(north.fetch()).thenReturn(null);
        String out = tools.get_north_flow(EFFECTIVE, null);
        assertThat(out)
                .contains("💰 北向资金流向分析")
                .contains("📅 日期: " + EFFECTIVE)
                .contains("⚠️ 暂无北向资金数据（数据源暂不可用）");
    }

    @Test
    void northFlowFormatsChannelsAndNetDirection() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        when(north.fetch()).thenReturn(new EastmoneyNorthFlowProvider.NorthFlowSnapshot(
                BigDecimal.valueOf(10000), BigDecimal.valueOf(-20000)));
        String out = tools.get_north_flow(EFFECTIVE, null);
        assertThat(out)
                .contains("【今日北向资金】")
                .contains("  • 沪股通: 1.00 亿元")
                .contains("  • 深股通: -2.00 亿元")
                .contains("  • 北向合计: 1.00 亿元 (净流出)");
    }

    @Test
    void northFlowAppendsRollbackLineWhenDateSwitched() {
        resolveTo("2026-12-08", "2026-12-05");
        when(north.fetch()).thenReturn(null);
        String out = tools.get_north_flow("2026-12-08", null);
        assertThat(out).contains("说明: 输入日期 2026-12-08 无可用数据，已切换到最近交易日 2026-12-05");
    }

    // ===== 两融 =====

    @Test
    void marginTradingSumsBalancesAndTrends() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        LocalDate end = LocalDate.parse(EFFECTIVE);
        stubCalendar(end, 5);
        List<LocalDate> dates = List.of(
                LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-09"),
                LocalDate.parse("2026-12-08"), LocalDate.parse("2026-12-07"),
                LocalDate.parse("2026-12-04"));
        double[] sse = {1000, 990, 980, 970, 950};
        double[] szse = {600, 590, 580, 570, 560};
        double[] bse = {20, 19, 18.5, 18, 18};
        double[] rq = {55, 54, 53, 52, 37};   // 各日融券余额合计（亿元）

        List<ExchangeMarginProvider.MarginRow> sseRows = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            sseRows.add(row(dates.get(i), ExchangeMarginProvider.SSE, sse[i], rq[i] / 3, sse[i] + rq[i] / 3));
        }
        when(margin.fetchSseRecent(30)).thenReturn(sseRows);
        when(margin.fetchSzse(Mockito.any())).thenAnswer(inv -> {
            int i = dates.indexOf(inv.getArgument(0));
            return row(dates.get(i), ExchangeMarginProvider.SZSE, szse[i], rq[i] / 3, szse[i] + rq[i] / 3);
        });
        when(margin.fetchBse(Mockito.any())).thenAnswer(inv -> {
            int i = dates.indexOf(inv.getArgument(0));
            return row(dates.get(i), ExchangeMarginProvider.BSE, bse[i], rq[i] / 3, bse[i] + rq[i] / 3);
        });

        String out = tools.get_margin_trading(EFFECTIVE, null);
        double totalRzye = sse[0] + szse[0] + bse[0];
        double prevRzye = sse[1] + szse[1] + bse[1];
        double firstRzye = sse[4] + szse[4] + bse[4];

        assertThat(out)
                .contains("📊 两融余额分析")
                .contains("【今日两融余额】")
                .contains(String.format("  • 融资余额: %.2f 亿元", totalRzye))
                .contains(String.format("  • 融券余额: %.2f 亿元", rq[0]))
                .contains(String.format("  • 两融余额: %.2f 亿元", totalRzye + rq[0]))
                .contains(String.format("  • 融资变化: 🔴 %.2f 亿元 (增加)", totalRzye - prevRzye))
                .contains(String.format("  • 近5日融资变化: %.2f 亿元", totalRzye - firstRzye));
    }

    @Test
    void marginTradingReportsMissingRecordWhenNoDataAtAll() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        stubCalendar(LocalDate.parse(EFFECTIVE), 5);
        when(margin.fetchSseRecent(30)).thenReturn(List.of());
        when(margin.fetchSzse(Mockito.any())).thenReturn(null);
        when(margin.fetchBse(Mockito.any())).thenReturn(null);

        String out = tools.get_margin_trading(EFFECTIVE, null);
        assertThat(out)
                .contains("【数据完整性】")
                .contains("  • 数据状态: 请求交易日无记录")
                .contains("  • 请求交易日: " + EFFECTIVE)
                .contains("  • 接口最新返回日期: 无")
                .contains("【使用限制】")
                .contains("  • 当前未获取到请求交易日的两融数据");
    }

    @Test
    void marginTradingReportsIncompleteCoverage() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        stubCalendar(LocalDate.parse(EFFECTIVE), 5);
        when(margin.fetchSseRecent(30)).thenReturn(List.of(
                row(LocalDate.parse(EFFECTIVE), ExchangeMarginProvider.SSE, 1000, 55, 1055)));
        when(margin.fetchSzse(Mockito.any())).thenReturn(null);
        when(margin.fetchBse(Mockito.any())).thenReturn(null);

        String out = tools.get_margin_trading(EFFECTIVE, null);
        assertThat(out)
                .contains("  • 数据状态: 不完整")
                .contains("  • 已返回交易所: 上交所")
                .contains("  • 缺失交易所: 深交所、北交所")
                .contains("  • 当前数据仅覆盖部分交易所，不代表 A 股全市场两融口径");
    }

    @Test
    void marginTradingBeforeBseEraOnlyRequiresShAndSz() {
        resolveTo("2020-06-01", "2020-06-01");
        stubCalendar(LocalDate.parse("2020-06-01"), 3);
        when(margin.fetchSseRecent(30)).thenReturn(List.of(
                row(LocalDate.parse("2020-06-01"), ExchangeMarginProvider.SSE, 800, 40, 840)));
        when(margin.fetchSzse(Mockito.any())).thenReturn(null);
        when(margin.fetchBse(Mockito.any())).thenReturn(null);

        String out = tools.get_margin_trading("2020-06-01", null);
        assertThat(out).contains("  • 缺失交易所: 深交所");
        assertThat(out).doesNotContain("北交所");
    }

    @Test
    void marginTradingFlagsDayChangeAnomaly() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        stubCalendar(LocalDate.parse(EFFECTIVE), 5);
        List<LocalDate> dates = List.of(
                LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-09"),
                LocalDate.parse("2026-12-08"), LocalDate.parse("2026-12-07"),
                LocalDate.parse("2026-12-04"));
        // 当日合计 6020 亿、次日合计 130 亿 → 单日变化 5890 亿 > max(6020*0.15, 1500) → 异常
        double[] sse = {1000, 100, 100, 100, 100};
        List<ExchangeMarginProvider.MarginRow> sseRows = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            sseRows.add(row(dates.get(i), ExchangeMarginProvider.SSE, sse[i], 20, sse[i] + 20));
        }
        when(margin.fetchSseRecent(30)).thenReturn(sseRows);
        when(margin.fetchSzse(Mockito.any())).thenAnswer(inv -> {
            int i = dates.indexOf(inv.getArgument(0));
            return row(dates.get(i), ExchangeMarginProvider.SZSE, i == 0 ? 5000 : 20, 20, i == 0 ? 5020 : 40);
        });
        when(margin.fetchBse(Mockito.any())).thenAnswer(inv -> {
            int i = dates.indexOf(inv.getArgument(0));
            return row(dates.get(i), ExchangeMarginProvider.BSE, 10, 10, 20);
        });

        String out = tools.get_margin_trading(EFFECTIVE, null);
        assertThat(out)
                .contains("【字段一致性检查】")
                .contains("  • ⚠️ 单日融资变化与当前余额相比波动过大")
                .contains("  • 变化字段可能存在口径差异或异常值，暂不据此延伸解读杠杆方向")
                .contains("【使用限制】")
                .contains("  • 当前仅可引用余额数值，不应依据异常变化字段判断资金方向");
        assertThat(out).doesNotContain("融资变化: 🔴");
    }

    // ===== 涨跌停 =====

    @Test
    void limitStatsCombinesDistributionAndPools() {
        resolveTo(EFFECTIVE, LocalDate.now().toString());
        when(breadth.snapshotDistribution()).thenReturn(new EastmoneyBreadthProvider.BreadthStats(
                100, 50, 10, 20, 30, 5, 10));
        when(pools.ztPool(Mockito.any())).thenReturn(new EastmoneyLimitPoolProvider.LimitPool(3, List.of(
                new EastmoneyLimitPoolProvider.PoolRow("000001", "平安银行", 1),
                new EastmoneyLimitPoolProvider.PoolRow("000002", "万科A", 2),
                new EastmoneyLimitPoolProvider.PoolRow("000003", "某某", 3))));
        when(pools.dtPool(Mockito.any())).thenReturn(new EastmoneyLimitPoolProvider.LimitPool(1, List.of(
                new EastmoneyLimitPoolProvider.PoolRow("000004", "某某", 0))));

        String out = tools.get_limit_stats(EFFECTIVE);
        assertThat(out)
                .contains("📈 涨跌停与涨跌家数分析")
                .contains("  • 上涨: 100 家 (62.5%)")
                .contains("  • 下跌: 50 家 (31.2%)")
                .contains("  • 平盘: 10 家")
                .contains("  • 涨跌比: 100:50")
                .contains("  • 涨幅>5%: 20 家")
                .contains("  • 涨幅3-5%: 30 家")
                .contains("  • 跌幅>5%: 5 家")
                .contains("  • 跌幅3-5%: 10 家")
                .contains("  • 涨幅居前个股数量明显多于跌幅居前个股 💰")
                .contains("【涨跌停统计】")
                .contains("  • 涨停: 3 家")
                .contains("  • 连板: 2 家")
                .contains("  • 跌停: 1 家");
    }

    @Test
    void limitStatsDegradesForPastDateWithoutPools() {
        resolveTo(EFFECTIVE, EFFECTIVE);   // 非当日 → clist 快照不适用
        when(pools.ztPool(Mockito.any())).thenReturn(null);
        when(pools.dtPool(Mockito.any())).thenReturn(null);

        String out = tools.get_limit_stats(EFFECTIVE);
        assertThat(out)
                .contains("⚠️ 暂无涨跌家数数据")
                .contains("  • 涨跌停明细名单暂不可用，无法确认当日涨停/跌停家数");
    }

    @Test
    void limitStatsOmitsPoolSectionWhenPoolsEmptyButPresent() {
        resolveTo(EFFECTIVE, EFFECTIVE);
        when(pools.ztPool(Mockito.any())).thenReturn(new EastmoneyLimitPoolProvider.LimitPool(0, List.of()));
        when(pools.dtPool(Mockito.any())).thenReturn(null);

        String out = tools.get_limit_stats(EFFECTIVE);
        assertThat(out).contains("⚠️ 暂无涨跌家数数据");
        assertThat(out).doesNotContain("【涨跌停统计】");
    }

    @Test
    void limitStatsMoneyEffectSignalBranches() {
        resolveTo(EFFECTIVE, LocalDate.now().toString());
        when(pools.ztPool(Mockito.any())).thenReturn(null);
        when(pools.dtPool(Mockito.any())).thenReturn(null);

        when(breadth.snapshotDistribution()).thenReturn(new EastmoneyBreadthProvider.BreadthStats(
                100, 100, 10, 40, 40, 40, 40));
        assertThat(tools.get_limit_stats(EFFECTIVE))
                .contains("  • 涨跌幅居前个股数量接近 📉");

        when(breadth.snapshotDistribution()).thenReturn(new EastmoneyBreadthProvider.BreadthStats(
                100, 100, 10, 90, 20, 40, 40));
        assertThat(tools.get_limit_stats(EFFECTIVE))
                .contains("  • 涨幅居前个股数量多于跌幅居前个股 📊");

        when(breadth.snapshotDistribution()).thenReturn(new EastmoneyBreadthProvider.BreadthStats(
                100, 100, 10, 20, 20, 90, 40));
        assertThat(tools.get_limit_stats(EFFECTIVE))
                .contains("  • 跌幅居前个股数量明显多于涨幅居前个股 ⚠️");
    }
}
