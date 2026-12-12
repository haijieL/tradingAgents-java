package com.tradingagents.tools.fundflow;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyBreadthProvider;
import com.tradingagents.data.provider.EastmoneyLimitPoolProvider;
import com.tradingagents.data.provider.EastmoneyNorthFlowProvider;
import com.tradingagents.data.provider.ExchangeMarginProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import com.tradingagents.tools.support.TradingDayResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 资金面工具：北向资金/两融余额（含数据完整性与异常值校验）/涨跌停与涨跌家数。
 * 北向=东财 kamt 快照（2024-08 起停止披露，走空数据降级）；两融=沪深北交易所官网按日汇总；
 * 涨跌家数=东财 clist 全市场聚合（仅当日快照），涨跌停=东财涨跌停池。
 */
@Component
@ToolCatalog(category = "market", dataSource = DataSourceHandling.SELF_CONTAINED, timeout = TimeoutTier.SLOW)
public class FundFlowTools {

    private static final Logger log = LoggerFactory.getLogger(FundFlowTools.class);
    private static final Locale LC = Locale.US;

    /** 北交所自该日起要求覆盖 */
    private static final LocalDate BSE_REQUIRED_FROM = LocalDate.of(2021, 11, 15);

    private final TradingDayResolver tradingDayResolver;
    private final TencentDataProvider tencentProvider;
    private final EastmoneyNorthFlowProvider northFlowProvider;
    private final ExchangeMarginProvider marginProvider;
    private final EastmoneyLimitPoolProvider limitPoolProvider;
    private final EastmoneyBreadthProvider breadthProvider;

    public FundFlowTools(TradingDayResolver tradingDayResolver,
                         TencentDataProvider tencentProvider,
                         EastmoneyNorthFlowProvider northFlowProvider,
                         ExchangeMarginProvider marginProvider,
                         EastmoneyLimitPoolProvider limitPoolProvider,
                         EastmoneyBreadthProvider breadthProvider) {
        this.tradingDayResolver = tradingDayResolver;
        this.tencentProvider = tencentProvider;
        this.northFlowProvider = northFlowProvider;
        this.marginProvider = marginProvider;
        this.limitPoolProvider = limitPoolProvider;
        this.breadthProvider = breadthProvider;
    }

    // ===== ① getNorthFlow =====

    /** 银行家舍入保留 1 位小数（HALF_UP 在 x.x5 边界会进位） */
    private static String pyFmt1(double value) {
        return new java.math.BigDecimal(Double.toString(value))
                .setScale(1, java.math.RoundingMode.HALF_EVEN)
                .toPlainString();
    }

    @Tool(description = "获取沪深港通北向资金（外资）流向数据，包括净流入/流出、沪股通、深股通明细。用于分析外资动向。")
    public String getNorthFlow(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate,
            @ToolParam(required = false, description = "回看交易日数，默认 10") Integer lookbackDays) {
        log.info("北向资金分析: date={}, lookback={}", tradeDate, lookbackDays);
        try {
            TradingDayResolver.Resolution r = tradingDayResolver.resolve(tradeDate);

            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "💰 北向资金流向分析",
                    "=".repeat(50),
                    "📅 日期: " + r.display(),
                    ""));
            if (!r.effective().equals(r.requested())) {
                lines.add(TradingDayResolver.rollbackLine(r));
                lines.add("");
            }

            // 北向净流入 2024-08 起停止披露：快照无值即视为无数据
            var snapshot = northFlowProvider.fetch();
            if (snapshot == null) {
                lines.add("⚠️ 暂无北向资金数据（数据源暂不可用）");
                return String.join("\n", lines);
            }

            double hgt = snapshot.hgtWanYuan().doubleValue();
            double sgt = snapshot.sgtWanYuan().doubleValue();
            double northMoney = hgt + sgt;

            lines.add("【今日北向资金】");
            lines.add(String.format(LC, "  • 沪股通: %.2f 亿元", hgt / 10000));
            lines.add(String.format(LC, "  • 深股通: %.2f 亿元", sgt / 10000));
            String flowText = northMoney > 0 ? "净流入" : "净流出";
            lines.add(String.format(LC, "  • 北向合计: %.2f 亿元 (%s)", Math.abs(northMoney) / 10000, flowText));
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("北向资金分析失败", e);
            return "❌ 北向资金分析失败: " + e.getMessage();
        }
    }

    // ===== ② getMarginTrading =====

    @Tool(description = "获取融资融券余额数据，分析杠杆资金（融资买入、融券卖出）动向。反映市场情绪和杠杆水平。")
    public String getMarginTrading(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate,
            @ToolParam(required = false, description = "回看交易日数，默认 10") Integer lookbackDays) {
        int lookback = lookbackDays == null || lookbackDays < 1 ? 10 : lookbackDays;
        log.info("两融余额分析: date={}, lookback={}", tradeDate, lookback);
        try {
            TradingDayResolver.Resolution r = tradingDayResolver.resolve(tradeDate);
            LocalDate start = r.effective().minusDays(lookback + 10);

            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "📊 两融余额分析",
                    "=".repeat(50),
                    "📅 日期: " + r.display(),
                    ""));
            if (!r.effective().equals(r.requested())) {
                lines.add(TradingDayResolver.rollbackLine(r));
                lines.add("");
            }

            List<ExchangeMarginProvider.MarginRow> rows = fetchWindow(start, r.effective());

            List<ExchangeMarginProvider.MarginRow> latestData = rows.stream()
                    .filter(row -> row.opDate().equals(r.effective()))
                    .toList();
            if (latestData.isEmpty()) {
                String latestPresent = rows.stream()
                        .map(ExchangeMarginProvider.MarginRow::opDate)
                        .max(Comparator.naturalOrder())
                        .map(LocalDate::toString)
                        .orElse("无");
                lines.add("【数据完整性】");
                lines.add("  • 数据状态: 请求交易日无记录");
                lines.add("  • 请求交易日: " + r.display());
                lines.add("  • 接口最新返回日期: " + latestPresent);
                lines.add("");
                lines.add("【使用限制】");
                lines.add("  • 当前未获取到请求交易日的两融数据");
                lines.add("  • 不应据此判断两融余额水平、单日变化或杠杆资金方向");
                lines.add("  • 可等待交易所更新当日数据后再做两融分析");
                return String.join("\n", lines);
            }

            List<String> missing = missingExchanges(latestData, r.effective());
            if (!missing.isEmpty()) {
                Set<String> present = latestData.stream()
                        .map(ExchangeMarginProvider.MarginRow::exchange)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                lines.add("【数据完整性】");
                lines.add("  • 数据状态: 不完整");
                lines.add("  • 已返回交易所: " + String.join("、", present));
                lines.add("  • 缺失交易所: " + String.join("、", missing));
                lines.add("");
                lines.add("【使用限制】");
                lines.add("  • 当前数据仅覆盖部分交易所，不代表 A 股全市场两融口径");
                lines.add("  • 不应据此判断两融余额水平、单日变化或杠杆资金方向");
                lines.add("  • 后续分析应明确标注数据缺失，不要将其外推为异常波动或杠杆变化");
                return String.join("\n", lines);
            }

            double rzye = latestData.stream().mapToDouble(ExchangeMarginProvider.MarginRow::rzyeYuan).sum() / 1e8;
            double rqye = latestData.stream().mapToDouble(ExchangeMarginProvider.MarginRow::rqyeYuan).sum() / 1e8;
            double rzrqye = latestData.stream().mapToDouble(ExchangeMarginProvider.MarginRow::rzrqyeYuan).sum() / 1e8;

            lines.add("【今日两融余额】");
            lines.add(String.format(LC, "  • 融资余额: %.2f 亿元", rzye));
            lines.add(String.format(LC, "  • 融券余额: %.2f 亿元", rqye));
            lines.add(String.format(LC, "  • 两融余额: %.2f 亿元", rzrqye));

            List<String> anomalyMessages = new ArrayList<>();
            List<LocalDate> uniqueDates = rows.stream()
                    .map(ExchangeMarginProvider.MarginRow::opDate)
                    .distinct()
                    .sorted(Comparator.reverseOrder())
                    .toList();

            if (uniqueDates.size() >= 2) {
                LocalDate prevDate = uniqueDates.get(1);
                double prevRzye = rows.stream()
                        .filter(row -> row.opDate().equals(prevDate))
                        .mapToDouble(ExchangeMarginProvider.MarginRow::rzyeYuan)
                        .sum() / 1e8;
                double change = rzye - prevRzye;
                if (Math.abs(change) > Math.max(rzye * 0.15, 1500)) {
                    anomalyMessages.add("单日融资变化与当前余额相比波动过大");
                } else {
                    String icon = change > 0 ? "🔴" : "🟢";
                    String text = change > 0 ? "增加" : "减少";
                    lines.add(String.format(LC, "  • 融资变化: %s %.2f 亿元 (%s)", icon, Math.abs(change), text));
                }
            }

            if (uniqueDates.size() >= 5) {
                LocalDate firstDate = uniqueDates.get(uniqueDates.size() - 1);
                double firstRzye = rows.stream()
                        .filter(row -> row.opDate().equals(firstDate))
                        .mapToDouble(ExchangeMarginProvider.MarginRow::rzyeYuan)
                        .sum() / 1e8;
                double totalChange = rzye - firstRzye;
                if (Math.abs(totalChange) > Math.max(rzye * 0.3, 3000)) {
                    anomalyMessages.add("近" + uniqueDates.size() + "日融资变化与当前余额相比波动过大");
                } else {
                    lines.add("");
                    lines.add("【近期趋势】");
                    lines.add(String.format(LC, "  • 近%d日融资变化: %.2f 亿元", uniqueDates.size(), totalChange));
                }
            }

            if (!anomalyMessages.isEmpty()) {
                lines.add("");
                lines.add("【字段一致性检查】");
                for (String message : anomalyMessages) {
                    lines.add("  • ⚠️ " + message);
                }
                lines.add("  • 变化字段可能存在口径差异或异常值，暂不据此延伸解读杠杆方向");
                lines.add("");
                lines.add("【使用限制】");
                lines.add("  • 当前仅可引用余额数值，不应依据异常变化字段判断资金方向");
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("两融余额分析失败", e);
            return "❌ 两融余额分析失败: " + e.getMessage();
        }
    }

    /** 窗口内（升序交易日）逐日拉取沪深北两融汇总 */
    private List<ExchangeMarginProvider.MarginRow> fetchWindow(LocalDate start, LocalDate end) {
        List<LocalDate> tradingDates = tradingDatesInWindow(start, end);
        Map<LocalDate, ExchangeMarginProvider.MarginRow> sseRows =
                marginProvider.fetchSseRecent(30).stream()
                        .collect(Collectors.toMap(ExchangeMarginProvider.MarginRow::opDate,
                                Function.identity(), (a, b) -> a));
        List<ExchangeMarginProvider.MarginRow> rows = new ArrayList<>();
        for (LocalDate date : tradingDates) {
            var sse = sseRows.get(date);
            if (sse != null) {
                rows.add(sse);
            }
            var szse = marginProvider.fetchSzse(date);
            if (szse != null) {
                rows.add(szse);
            }
            var bse = marginProvider.fetchBse(date);
            if (bse != null) {
                rows.add(bse);
            }
        }
        return rows;
    }

    /** 窗口内交易日（上证日线日历） */
    private List<LocalDate> tradingDatesInWindow(LocalDate start, LocalDate end) {
        int days = (int) ChronoUnit.DAYS.between(start, LocalDate.now()) + 5;
        List<KlineRecord> bars = tencentProvider.fetchKlineDataBySecid("sh000001", days, 101);
        return bars.stream()
                .map(KlineRecord::tradeDate)
                .filter(d -> !d.isBefore(start) && !d.isAfter(end))
                .sorted()
                .distinct()
                .toList();
    }

    /** 沪深必备，北交所自 2021-11-15 起必备 */
    private static List<String> missingExchanges(List<ExchangeMarginProvider.MarginRow> latestData, LocalDate date) {
        Set<String> present = latestData.stream()
                .map(ExchangeMarginProvider.MarginRow::exchange)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> missing = new ArrayList<>();
        if (!present.contains(ExchangeMarginProvider.SSE)) {
            missing.add(ExchangeMarginProvider.SSE);
        }
        if (!present.contains(ExchangeMarginProvider.SZSE)) {
            missing.add(ExchangeMarginProvider.SZSE);
        }
        if (!date.isBefore(BSE_REQUIRED_FROM) && !present.contains(ExchangeMarginProvider.BSE)) {
            missing.add(ExchangeMarginProvider.BSE);
        }
        return missing;
    }

    // ===== ③ getLimitStats =====

    @Tool(description = "获取涨跌停家数、涨跌家数统计，用于评估市场情绪和赚钱效应。涨停多通常表示市场活跃。")
    public String getLimitStats(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate) {
        log.info("涨跌停统计: date={}", tradeDate);
        try {
            TradingDayResolver.Resolution r = tradingDayResolver.resolve(tradeDate);

            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "📈 涨跌停与涨跌家数分析",
                    "=".repeat(50),
                    "📅 日期: " + r.display(),
                    ""));

            // clist 快照仅当前交易日有效
            EastmoneyBreadthProvider.BreadthStats stats =
                    r.effective().equals(LocalDate.now()) ? breadthProvider.snapshotDistribution() : null;
            if (stats != null) {
                long total = stats.total();
                double upRatio = total > 0 ? stats.up() * 100.0 / total : 0;
                double downRatio = total > 0 ? stats.down() * 100.0 / total : 0;
                lines.add("【涨跌家数】");
                lines.add("  • 上涨: " + stats.up() + " 家 (" + pyFmt1(upRatio) + "%)");
                lines.add("  • 下跌: " + stats.down() + " 家 (" + pyFmt1(downRatio) + "%)");
                lines.add("  • 平盘: " + stats.flat() + " 家");
                lines.add("  • 涨跌比: " + stats.up() + ":" + stats.down());
                lines.add("");
                lines.add("【涨跌幅分布】");
                lines.add("  • 涨幅>5%: " + stats.upGte5() + " 家");
                lines.add("  • 涨幅3-5%: " + stats.up3to5() + " 家");
                lines.add("  • 跌幅>5%: " + stats.downLteMinus5() + " 家");
                lines.add("  • 跌幅3-5%: " + stats.down3to5() + " 家");

                long profitStocks = stats.upGte5() + stats.up3to5();
                long lossStocks = stats.downLteMinus5() + stats.down3to5();
                String effect;
                if (profitStocks > lossStocks * 2) {
                    effect = "涨幅居前个股数量明显多于跌幅居前个股 💰";
                } else if (profitStocks > lossStocks) {
                    effect = "涨幅居前个股数量多于跌幅居前个股 📊";
                } else if (lossStocks > profitStocks * 2) {
                    effect = "跌幅居前个股数量明显多于涨幅居前个股 ⚠️";
                } else {
                    effect = "涨跌幅居前个股数量接近 📉";
                }
                lines.add("  • " + effect);
            } else {
                lines.add("⚠️ 暂无涨跌家数数据");
            }

            var ztPool = limitPoolProvider.ztPool(r.effective());
            var dtPool = limitPoolProvider.dtPool(r.effective());
            if (ztPool != null || dtPool != null) {
                List<String> detailLines = new ArrayList<>();
                if (ztPool != null && !ztPool.rows().isEmpty()) {
                    detailLines.add("  • 涨停: " + ztPool.rows().size() + " 家");
                    long multiBoard = ztPool.rows().stream().filter(row -> row.lbc() >= 2).count();
                    if (multiBoard > 0) {
                        detailLines.add("  • 连板: " + multiBoard + " 家");
                    }
                }
                if (dtPool != null && !dtPool.rows().isEmpty()) {
                    detailLines.add("  • 跌停: " + dtPool.rows().size() + " 家");
                }
                if (!detailLines.isEmpty()) {
                    lines.add("");
                    lines.add("【涨跌停统计】");
                    lines.addAll(detailLines);
                }
            } else {
                lines.add("");
                lines.add("【涨跌停统计】");
                lines.add("  • 涨跌停明细名单暂不可用，无法确认当日涨停/跌停家数");
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("涨跌停统计失败", e);
            return "❌ 涨跌停统计失败: " + e.getMessage();
        }
    }
}
