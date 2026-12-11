package com.tradingagents.tools.index;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.entity.StockInfo;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyIndexSnapshotProvider;
import com.tradingagents.data.provider.EastmoneySectorProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.data.repository.StockInfoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class IndexToolsTest {

    private TencentDataProvider tencent;
    private EastmoneyDataProvider eastmoney;
    private EastmoneyIndexSnapshotProvider snapshot;
    private EastmoneySectorProvider sector;
    private StockInfoRepository stockRepo;
    private IndexTools tools;

    /** 生成一段连续交易日（跳过周末）的升序日线，价格按日期递增 */
    private static List<KlineRecord> dailyBars(LocalDate end, int count, double basePrice) {
        List<LocalDate> dates = new ArrayList<>();
        LocalDate d = end;
        while (dates.size() < count) {
            if (d.getDayOfWeek().getValue() <= 5) {
                dates.add(d);
            }
            d = d.minusDays(1);
        }
        dates.sort(java.util.Comparator.comparing(LocalDate::toEpochDay));
        List<KlineRecord> bars = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            double price = basePrice + i;
            bars.add(new KlineRecord(dates.get(i),
                    BigDecimal.valueOf(price), BigDecimal.valueOf(price + 1),
                    BigDecimal.valueOf(price - 1), BigDecimal.valueOf(price),
                    1_000_000L, BigDecimal.valueOf(price * 1_000_000),
                    BigDecimal.valueOf(0.5), BigDecimal.valueOf(1.0),
                    BigDecimal.valueOf(0.5), BigDecimal.valueOf(1.0)));
        }
        return bars;
    }

    @BeforeEach
    void setUp() {
        tencent = Mockito.mock(TencentDataProvider.class);
        eastmoney = Mockito.mock(EastmoneyDataProvider.class);
        snapshot = Mockito.mock(EastmoneyIndexSnapshotProvider.class);
        sector = Mockito.mock(EastmoneySectorProvider.class);
        stockRepo = Mockito.mock(StockInfoRepository.class);
        tools = new IndexTools(tencent, eastmoney, snapshot, sector, stockRepo,
                new com.tradingagents.tools.support.TradingDayResolver(tencent));
    }

    /** 上证指数日线（交易日回退依赖） */
    private void stubShCalendar(LocalDate end, int days) {
        when(tencent.fetchKlineDataBySecid(Mockito.eq("sh000001"), anyInt(), anyInt()))
                .thenReturn(dailyBars(end, days, 3000));
    }

    @Test
    void indexDataEmitsFiveIndicesWithTrendLines() {
        LocalDate end = LocalDate.of(2026, 12, 10);
        stubShCalendar(end, 10);
        // 每个指数 60 根连续上行 bar → 多头排列
        when(tencent.fetchKlineDataBySecid(Mockito.matches("(sh|sz)\\d{6}"), anyInt(), anyInt()))
                .thenAnswer(inv -> dailyBars(end, 70, 3000));

        String out = tools.get_index_data("2026-12-10", 60);
        assertThat(out)
                .startsWith("📈 主要指数走势分析\n" + "=".repeat(50))
                .contains("📅 分析日期: 2026-12-10")
                .contains("📆 回看周期: 60 交易日")
                .contains("【主要指数表现】")
                .contains("🔴 上证指数(000001.SH): ")
                .contains("🔴 深证成指(399001.SZ): ")
                .contains("🔴 创业板指(399006.SZ): ")
                .contains("🔴 沪深300(000300.SH): ")
                .contains("🔴 中证500(000905.SH): ")
                .contains("| 📈 多头排列");
    }

    @Test
    void indexDataFlagsInsufficientData() {
        stubShCalendar(LocalDate.of(2026, 12, 10), 10);
        when(tencent.fetchKlineDataBySecid(Mockito.matches("(sh|sz)\\d{6}"), anyInt(), anyInt()))
                .thenReturn(List.of()); // 无数据 → 暂无数据行

        String out = tools.get_index_data("2026-12-10", 60);
        assertThat(out).contains("  上证指数: 暂无数据");
    }

    @Test
    void marketCycleEmitsRuleVerdictAndYearPosition() {
        LocalDate end = LocalDate.of(2026, 12, 10);
        stubShCalendar(end, 10);
        // 260 根连续上行（≥250 让 MA250 独立取值，否则 CN 降级 MA250=MA120 使多头判定不成立）
        when(tencent.fetchKlineDataBySecid(Mockito.eq("sh000001"), anyInt(), anyInt()))
                .thenReturn(dailyBars(end, 260, 3000));

        String out = tools.identify_market_cycle("2026-12-10");
        assertThat(out)
                .contains("🔄 市场周期判断")
                .contains("🎯 规则识别区间: 价格位于多头排列区间 🐂")
                .contains("📍 年内位置: 99.6% (0%=年内低点, 100%=年内高点)")
                .contains("该结果为基于均线关系与年内位置的规则识别，不代表趋势确认")
                .contains("【均线系统】")
                .contains("MA250");
    }

    @Test
    void marketCycleInsufficientData() {
        stubShCalendar(LocalDate.of(2026, 12, 10), 30);
        when(tencent.fetchKlineDataBySecid(Mockito.eq("sh000001"), anyInt(), anyInt()))
                .thenReturn(dailyBars(LocalDate.of(2026, 12, 10), 30, 3000));

        String out = tools.identify_market_cycle("2026-12-10");
        assertThat(out).contains("⚠️ 数据不足，无法判断市场周期");
    }

    @Test
    void indexTechnicalEmitsThreeIndicatorsAndRuleTags() {
        LocalDate end = LocalDate.of(2026, 12, 10);
        stubShCalendar(end, 100);
        List<KlineRecord> bars = new ArrayList<>();
        // 交替小涨跌 → 各信号确定
        double price = 3000;
        LocalDate d = end.minusDays(120);
        while (d.isBefore(end) || d.equals(end)) {
            if (d.getDayOfWeek().getValue() <= 5) {
                double delta = (bars.size() % 3 == 0) ? 8 : (bars.size() % 3 == 1 ? -3 : 4);
                price += delta;
                bars.add(new KlineRecord(d, BigDecimal.valueOf(price), BigDecimal.valueOf(price + 2),
                        BigDecimal.valueOf(price - 2), BigDecimal.valueOf(price), 100_000L,
                        BigDecimal.valueOf(price * 100_000), null, null, null, null));
            }
            d = d.plusDays(1);
        }
        when(tencent.fetchKlineDataBySecid(Mockito.anyString(), anyInt(), anyInt())).thenReturn(bars);

        String out = tools.get_index_technical("2026-12-10", 60);
        assertThat(out)
                .contains("📉 指数技术指标分析")
                .contains("【上证指数 技术指标】")
                .contains("📊 MACD 指标:")
                .contains("• DIF:")
                .contains("• DEA:")
                .contains("• MACD柱:")
                .contains("• 信号: ")
                .contains("📊 RSI 指标:")
                .contains("• RSI(14):")
                .contains("📊 KDJ 指标:")
                .contains("【指标规则标签】")
                .contains("偏上规则标签数量: ")
                .contains("偏下规则标签数量: ")
                .contains("以上标签仅描述指标当前规则位置，不等同于市场结论");
    }

    @Test
    void sectorDataRanksSectorPerformance() {
        LocalDate end = LocalDate.of(2026, 12, 10);
        stubShCalendar(end, 10);
        when(stockRepo.findById("600519")).thenReturn(Optional.of(stockInfo("贵州茅台", "白酒")));
        when(sector.stockSectors("1.600519")).thenReturn(List.of(
                new EastmoneySectorProvider.StockSector("BK1277", "白酒Ⅱ", BigDecimal.valueOf(1.5)),
                new EastmoneySectorProvider.StockSector("BK1059", "百元股", BigDecimal.valueOf(-0.5))));
        // 板块 A 上行 10%，板块 B 下行 5%
        when(eastmoney.fetchKlinesBySecid(Mockito.eq("90.BK1277"), anyInt(), anyInt()))
                .thenReturn(dailyBars(end, 30, 100));
        when(eastmoney.fetchKlinesBySecid(Mockito.eq("90.BK1059"), anyInt(), anyInt()))
                .thenAnswer(inv -> {
                    List<KlineRecord> bars = dailyBars(end, 30, 100);
                    List<KlineRecord> falling = new ArrayList<>();
                    for (int i = 0; i < bars.size(); i++) {
                        KlineRecord k = bars.get(i);
                        falling.add(new KlineRecord(k.tradeDate(), k.open(), k.high(), k.low(),
                                BigDecimal.valueOf(100 - i), k.volume(), k.amount(), null, null, null, null));
                    }
                    return falling;
                });

        String out = tools.get_sector_data("600519", "2026-12-10", 20);
        assertThat(out)
                .startsWith("📊 板块表现分析报告")
                .contains("🎯 目标股票: 600519")
                .contains("🏭 所属行业: 白酒")
                .contains("📌 所属板块数: 2 个")
                .contains("【板块涨跌幅排行】");
        // 上行板块排在下行板块前
        int up = out.indexOf("白酒Ⅱ");
        int down = out.indexOf("百元股");
        assertThat(up).isLessThan(down);
        assertThat(out).contains("📈 ");
        assertThat(out).contains("📉 ");
    }

    @Test
    void sectorDataFailsWithoutIndustry() {
        stubShCalendar(LocalDate.of(2026, 12, 10), 10);
        when(stockRepo.findById("600519")).thenReturn(Optional.empty());
        String out = tools.get_sector_data("600519", "2026-12-10", 20);
        assertThat(out).isEqualTo("⚠️ 无法获取股票 600519 的行业信息");
    }

    @Test
    void marketOverviewAddsFallbackDateNote() {
        stubShCalendar(LocalDate.of(2026, 12, 10), 10);
        // 四大指数最新交易日均为 12-10（请求 12-12 周六 → 注明回退）
        when(tencent.fetchKlineDataBySecid(Mockito.matches("(sh|sz)\\d{6}"), anyInt(), anyInt()))
                .thenAnswer(inv -> dailyBars(LocalDate.of(2026, 12, 10), 8, 3000));

        String out = tools.get_china_market_overview("2026-12-12");
        assertThat(out)
                .startsWith("# 中国市场概览\n**分析基准日期**: 2026-12-12（请求日期：2026-12-12，实际使用：2026-12-10）")
                .contains("## 📉 主要指数表现")
                .contains("### 上证指数 (000001.SH)")
                .contains("### 科创50 (000688.SH)")
                .contains("(注：2026-12-12 无数据，使用最近交易日 2026-12-10)")
                .contains("- **成交量**: ")
                .contains("- **成交额**: ");
    }

    @Test
    void breadthOutputsScaleAndTurnoverSections() {
        tools = new IndexTools(tencent, eastmoney, snapshot, sector, stockRepo,
                new com.tradingagents.tools.support.TradingDayResolver(tencent)) {
            @Override
            protected long clistTotal(String fs) {
                return "m:1+t:2,m:1+t:23".equals(fs) ? 1700 : 2800;
            }
        };
        LocalDate end = LocalDate.of(2026, 12, 10);
        stubShCalendar(end, 10);
        when(snapshot.fetch("1.000001")).thenReturn(new EastmoneyIndexSnapshotProvider.IndexSnapshot(
                360000L, 359000L, BigDecimal.valueOf(0.25), BigDecimal.valueOf(1.15),
                BigDecimal.valueOf(6.3e13), BigDecimal.valueOf(6.0e11)));
        when(snapshot.fetch("0.399001")).thenReturn(new EastmoneyIndexSnapshotProvider.IndexSnapshot(
                120000L, 119000L, BigDecimal.valueOf(0.30), BigDecimal.valueOf(2.10),
                BigDecimal.valueOf(3.3e13), BigDecimal.valueOf(5.0e11)));

        String out = tools.get_market_breadth("2026-12-10");
        assertThat(out)
                .contains("📊 市场宽度分析")
                .contains("【市场规模】")
                .contains("• 上市公司总数: ")
                .contains("【成交统计】")
                .contains("  • 总成交额: 11000.00 亿元")
                .contains("    - 上海市场: 6000.00 亿元 (54.5%)")
                .contains("    - 深圳市场: 5000.00 亿元 (45.5%)")
                .contains("• 平均每家上市公司成交额: ");
    }

    @Test
    void environmentOutputsSnapshotsAndVolatility() {
        LocalDate end = LocalDate.of(2026, 12, 10);
        stubShCalendar(end, 40);
        when(tencent.fetchKlineDataBySecid(Mockito.eq("sh000001"), anyInt(), anyInt()))
                .thenReturn(dailyBars(end, 40, 3000));
        when(snapshot.fetch("1.000001")).thenReturn(new EastmoneyIndexSnapshotProvider.IndexSnapshot(
                360000L, 359000L, BigDecimal.valueOf(0.25), BigDecimal.valueOf(1.15),
                BigDecimal.valueOf(6.0e13), BigDecimal.valueOf(6.0e11)));
        when(snapshot.fetch("0.399001")).thenReturn(new EastmoneyIndexSnapshotProvider.IndexSnapshot(
                120000L, 119000L, BigDecimal.valueOf(0.30), BigDecimal.valueOf(2.10),
                BigDecimal.valueOf(3.3e13), BigDecimal.valueOf(5.0e11)));
        when(snapshot.fetch("0.399006")).thenReturn(null); // 创业板指无快照 → 暂无快照数据

        String out = tools.get_market_environment("2026-12-10");
        assertThat(out)
                .contains("🌐 市场环境评估")
                .contains("【指数运行快照】")
                .contains("  上证指数:")
                .contains("      换手率: 1.15%")
                .contains("      总市值: 6.00 万亿")
                .contains("  创业板指: 暂无快照数据")
                .contains("【波动率】")
                .contains("  • 20日年化波动率:");
    }

    private StockInfo stockInfo(String name, String industry) {
        StockInfo info = new StockInfo();
        info.setCode("600519");
        info.setName(name);
        info.setIndustry(industry);
        return info;
    }
}
