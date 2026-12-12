package com.tradingagents.tools.index;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyIndexSnapshotProvider;
import com.tradingagents.data.provider.EastmoneySectorProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.data.repository.StockInfoRepository;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import com.tradingagents.tools.support.Indicators;
import com.tradingagents.tools.support.TradingDayResolver;
import com.tradingagents.tools.support.TradingDays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 大盘族工具：指数走势/市场宽度/市场环境/周期识别/指数技术/板块表现/市场概览。
 * 指数日线数据源=腾讯，市场统计/板块=东财。
 */
@Component
@ToolCatalog(category = "market", dataSource = DataSourceHandling.SELF_CONTAINED, timeout = TimeoutTier.NORMAL)
public class IndexTools {

    private static final Logger log = LoggerFactory.getLogger(IndexTools.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Locale LC = Locale.US;

    /** 五大指数（顺序固定） */
    private static final Map<String, String> MAIN_INDICES = new LinkedHashMap<>();
    /** 市场概览四大指数 */
    private static final Map<String, String> OVERVIEW_INDICES = new LinkedHashMap<>();

    static {
        MAIN_INDICES.put("000001.SH", "上证指数");
        MAIN_INDICES.put("399001.SZ", "深证成指");
        MAIN_INDICES.put("399006.SZ", "创业板指");
        MAIN_INDICES.put("000300.SH", "沪深300");
        MAIN_INDICES.put("000905.SH", "中证500");
        OVERVIEW_INDICES.put("000001.SH", "上证指数");
        OVERVIEW_INDICES.put("399001.SZ", "深证成指");
        OVERVIEW_INDICES.put("399006.SZ", "创业板指");
        OVERVIEW_INDICES.put("000688.SH", "科创50");
    }

    /** 指数代码（000001.SH 形式）→ 腾讯指数 secid */
    private static String tencentCode(String tsCode) {
        String market = tsCode.endsWith(".SH") ? "sh" : "sz";
        return market + tsCode.substring(0, 6);
    }

    /** 指数代码 → 东财指数 secid */
    private static String eastSecid(String tsCode) {
        return (tsCode.endsWith(".SH") ? "1." : "0.") + tsCode.substring(0, 6);
    }

    private final TencentDataProvider tencentProvider;
    private final EastmoneyDataProvider eastmoneyProvider;
    private final EastmoneyIndexSnapshotProvider snapshotProvider;
    private final EastmoneySectorProvider sectorProvider;
    private final StockInfoRepository stockRepo;
    private final TradingDayResolver tradingDayResolver;

    public IndexTools(TencentDataProvider tencentProvider,
                      EastmoneyDataProvider eastmoneyProvider,
                      EastmoneyIndexSnapshotProvider snapshotProvider,
                      EastmoneySectorProvider sectorProvider,
                      StockInfoRepository stockRepo,
                      TradingDayResolver tradingDayResolver) {
        this.tencentProvider = tencentProvider;
        this.eastmoneyProvider = eastmoneyProvider;
        this.snapshotProvider = snapshotProvider;
        this.sectorProvider = sectorProvider;
        this.stockRepo = stockRepo;
        this.tradingDayResolver = tradingDayResolver;
    }

    // ===== 交易日回退（19 点 cutoff + 上证近段日线找最近交易日） =====

    private TradingDayResolver.Resolution resolveTradeDate(String tradeDate) {
        return tradingDayResolver.resolve(tradeDate);
    }

    private static String requestText(TradingDayResolver.Resolution r) {
        return TradingDayResolver.requestText(r);
    }

    /** environment/cycle/index_technical 的回退说明行 */
    private static String rollbackLine(TradingDayResolver.Resolution r) {
        return TradingDayResolver.rollbackLine(r);
    }

    /** 取窗口内升序日线 */
    private List<KlineRecord> indexDaily(String tsCode, LocalDate start, LocalDate end) {
        int days = (int) java.time.temporal.ChronoUnit.DAYS.between(start, LocalDate.now()) + 5;
        List<KlineRecord> bars = tencentProvider.fetchKlineDataBySecid(tencentCode(tsCode), days, 101);
        List<KlineRecord> out = new ArrayList<>();
        for (KlineRecord k : bars) {
            LocalDate d = k.tradeDate();
            if (!d.isBefore(start) && !d.isAfter(end)) {
                out.add(k);
            }
        }
        out.sort(Comparator.comparing(KlineRecord::tradeDate));
        return out;
    }

    private static double close(KlineRecord k) {
        return k.close().doubleValue();
    }

    /** 当日涨跌幅：数据源无现成 pct 时按收盘价自算（(close/prev-1)*100） */
    private static double pctChg(List<KlineRecord> bars) {
        int n = bars.size();
        if (n < 2) {
            return 0;
        }
        double prev = close(bars.get(n - 2));
        return prev == 0 ? 0 : (close(bars.get(n - 1)) / prev - 1) * 100;
    }

    // ===== ① getIndexData =====

    @Tool(description = "分析主要指数走势（上证/深证成指/创业板指/沪深300/中证500）：今日/5日/20日涨跌幅与均线排列")
    public String getIndexData(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate,
            @ToolParam(required = false, description = "回看交易日数，默认 60") Integer lookbackDays) {
        int lookback = lookbackDays == null || lookbackDays < 1 ? 60 : lookbackDays;
        log.info("指数走势分析: date={}, lookback={}", tradeDate, lookback);
        try {
            TradingDayResolver.Resolution r = resolveTradeDate(tradeDate);
            LocalDate start = r.effective().minusDays(lookback + 30);

            List<String> lines = new ArrayList<>(List.of(
                    "📈 主要指数走势分析",
                    "=".repeat(50),
                    "📅 分析日期: " + r.display(),
                    "📆 回看周期: " + lookback + " 交易日",
                    "",
                    "【主要指数表现】"));

            if (!r.effective().equals(r.requested())) {
                lines.add(4, "说明: " + TradingDays.stableCutoffNote(requestText(r), r.display(),
                        "大盘分析所需的当日收盘后日频数据"));
                lines.add(5, "");
            }

            for (Map.Entry<String, String> entry : MAIN_INDICES.entrySet()) {
                List<KlineRecord> bars = indexDaily(entry.getKey(), start, r.effective());
                if (bars.isEmpty()) {
                    lines.add("  " + entry.getValue() + ": 暂无数据");
                    continue;
                }
                if (bars.size() < 5) {
                    lines.add("  " + entry.getValue() + ": 数据不足");
                    continue;
                }
                int n = bars.size();
                double close = close(bars.get(n - 1));
                double todayPct = pctChg(bars);
                double pct5d = (close / close(bars.get(n - 5)) - 1) * 100;
                double pct20d = n >= 20 ? (close / close(bars.get(n - 20)) - 1) * 100 : 0;

                double ma5 = tailMean(bars, 5);
                double ma20 = n >= 20 ? tailMean(bars, 20) : ma5;
                double ma60 = n >= 60 ? tailMean(bars, 60) : ma20;

                String trend;
                if (close > ma5 && ma5 > ma20 && ma20 > ma60) {
                    trend = "📈 多头排列";
                } else if (close < ma5 && ma5 < ma20 && ma20 < ma60) {
                    trend = "📉 空头排列";
                } else {
                    trend = "📊 震荡整理";
                }
                String icon = todayPct > 0 ? "🔴" : (todayPct < 0 ? "🟢" : "⚪");

                lines.add(String.format(LC, "  %s %s(%s): %.2f", icon, entry.getValue(), entry.getKey(), close));
                lines.add(String.format(LC, "      今日: %+.2f%% | 5日: %+.2f%% | 20日: %+.2f%% | %s",
                        todayPct, pct5d, pct20d, trend));
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("指数走势分析失败", e);
            return "❌ 指数走势分析失败: " + e.getMessage();
        }
    }

    private static double tailMean(List<KlineRecord> bars, int n) {
        int from = Math.max(0, bars.size() - n);
        double sum = 0;
        for (int i = from; i < bars.size(); i++) {
            sum += close(bars.get(i));
        }
        return sum / (bars.size() - from);
    }

    // ===== ② getMarketBreadth =====

    @Tool(description = "分析市场宽度：沪/深两市上市公司数、总成交额及占比、平均每家成交额等市场规模与成交统计")
    public String getMarketBreadth(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate) {
        log.info("市场宽度分析: date={}", tradeDate);
        try {
            TradingDayResolver.Resolution r = resolveTradeDate(tradeDate);
            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "📊 市场宽度分析",
                    "=".repeat(50),
                    "📅 日期: " + r.display(),
                    ""));

            long shCount = clistTotal("m:1+t:2,m:1+t:23");
            long szCount = clistTotal("m:0+t:6,m:0+t:80");
            if (shCount > 0 || szCount > 0) {
                double shAmount = indexAmount("000001.SH");
                double szAmount = indexAmount("399001.SZ");
                double totalAmount = shAmount + szAmount;
                double shVol = indexVolumeYiGu("000001.SH");
                double szVol = indexVolumeYiGu("399001.SZ");
                double totalVol = shVol + szVol;
                long totalCount = shCount + szCount;

                lines.add("【市场规模】");
                lines.add("  • 上市公司总数: " + totalCount + " 家");
                lines.add("    - 上海市场: " + shCount + " 家");
                lines.add("    - 深圳市场: " + szCount + " 家");
                lines.add("");
                lines.add("【成交统计】");
                lines.add(String.format(LC, "  • 总成交额: %.2f 亿元", totalAmount));
                lines.add(totalAmount > 0
                        ? String.format(LC, "    - 上海市场: %.2f 亿元 (%.1f%%)", shAmount, shAmount / totalAmount * 100)
                        : "    - 上海市场: 0.00 亿元");
                lines.add(totalAmount > 0
                        ? String.format(LC, "    - 深圳市场: %.2f 亿元 (%.1f%%)", szAmount, szAmount / totalAmount * 100)
                        : "    - 深圳市场: 0.00 亿元");
                if (totalVol > 0) {
                    lines.add(String.format(LC, "  • 总成交量: %.2f 亿股", totalVol));
                }
                if (totalAmount > 0) {
                    double avg = totalCount > 0 ? totalAmount / totalCount : 0;
                    lines.add(String.format(LC, "  • 平均每家上市公司成交额: %.2f 亿元", avg));
                }
            } else {
                lines.add("⚠️ 暂无市场统计数据");
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("市场宽度分析失败", e);
            return "❌ 市场宽度分析失败: " + e.getMessage();
        }
    }

    /** 沪/深上市公司家数：clist 快照 total（只取分页元数据，不拉列表） */
    protected long clistTotal(String fs) {
        try {
            String url = "https://push2.eastmoney.com/api/qt/clist/get?pn=1&pz=1&po=1&np=1&fltt=2&invt=2"
                    + "&fid=f3&fs=" + fs + "&fields=f12&ut=b2884a393a59ad64002292a3e90d46a5";
            var root = com.tradingagents.data.util.JsonHttpClient.getJson(url);
            return root.path("data").path("total").asLong(0);
        } catch (Exception e) {
            log.warn("clist total fetch failed for {}: {}", fs, e.getMessage());
            return 0;
        }
    }

    private double indexAmount(String tsCode) {
        var snap = snapshotProvider.fetch(eastSecid(tsCode));
        return snap == null || snap.amountYuan() == null
                ? 0 : snap.amountYuan().doubleValue() / 1e8;
    }

    /** 成交量（手）→ 亿股 */
    private double indexVolumeYiGu(String tsCode) {
        var snap = snapshotProvider.fetch(eastSecid(tsCode));
        return snap == null || snap.latestX100() == null ? 0 : snapshotVolumeYiGu(eastSecid(tsCode));
    }

    private double snapshotVolumeYiGu(String secid) {
        try {
            String url = "https://push2.eastmoney.com/api/qt/stock/get?secid=" + secid
                    + "&fields=f5&ut=b2884a393a59ad64002292a3e90d46a5";
            var root = com.tradingagents.data.util.JsonHttpClient.getJson(url);
            long volHand = root.path("data").path("f5").asLong(0);
            return volHand / 1_000_000.0;
        } catch (Exception e) {
            return 0;
        }
    }

    // ===== ③ getMarketEnvironment =====

    @Tool(description = "评估市场环境：前三大指数换手率与总市值快照、上证20日年化波动率（纯事实数据）")
    public String getMarketEnvironment(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate) {
        log.info("市场环境评估: date={}", tradeDate);
        try {
            TradingDayResolver.Resolution r = resolveTradeDate(tradeDate);
            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "🌐 市场环境评估",
                    "=".repeat(50),
                    "📅 日期: " + r.display(),
                    "",
                    "【指数运行快照】"));

            if (!r.effective().equals(r.requested())) {
                lines.add(rollbackLine(r));
                lines.add("");
            }

            int shown = 0;
            for (Map.Entry<String, String> entry : MAIN_INDICES.entrySet()) {
                if (shown >= 3) {
                    break;
                }
                shown++;
                var snap = snapshotProvider.fetch(eastSecid(entry.getKey()));
                if (snap == null) {
                    lines.add("  " + entry.getValue() + ": 暂无快照数据");
                    continue;
                }
                String turnover = snap.turnoverRate() == null ? "N/A" : snap.turnoverRate().toPlainString();
                double totalMvWanYi = snap.totalMarketCapYuan() == null
                        ? 0 : snap.totalMarketCapYuan().doubleValue() / 1e13;
                lines.add("  " + entry.getValue() + ":");
                lines.add("      换手率: " + turnover + "%");
                lines.add(String.format(LC, "      总市值: %.2f 万亿", totalMvWanYi));
            }

            lines.add("");
            lines.add("【波动率】");
            List<KlineRecord> bars = indexDaily("000001.SH", r.effective().minusDays(30), r.effective());
            if (bars.size() >= 20) {
                double[] returns = new double[bars.size()];
                for (int i = 0; i < bars.size(); i++) {
                    java.math.BigDecimal pct = bars.get(i).changePct();
                    returns[i] = pct != null ? pct.doubleValue() : pctChg(bars.subList(Math.max(0, i - 1), i + 1));
                }
                double std = sampleStd(returns);
                double volatility = std * Math.sqrt(252);
                lines.add(String.format(LC, "  • 20日年化波动率: %.2f%%", volatility));
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("市场环境评估失败", e);
            return "❌ 市场环境评估失败: " + e.getMessage();
        }
    }

    private static double sampleStd(double[] values) {
        int n = values.length;
        double mean = 0;
        for (double v : values) {
            mean += v;
        }
        mean /= n;
        double ss = 0;
        for (double v : values) {
            ss += (v - mean) * (v - mean);
        }
        return Math.sqrt(ss / (n - 1));
    }

    // ===== ④ identifyMarketCycle =====

    @Tool(description = "识别市场周期：基于上证指数均线排列（MA60/120/250）与年内位置的规则识别")
    public String identifyMarketCycle(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate) {
        log.info("市场周期判断: date={}", tradeDate);
        try {
            TradingDayResolver.Resolution r = resolveTradeDate(tradeDate);
            List<KlineRecord> bars = indexDaily("000001.SH", r.effective().minusDays(365), r.effective());

            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "🔄 市场周期判断",
                    "=".repeat(50),
                    "📅 日期: " + r.display()));

            if (!r.effective().equals(r.requested())) {
                lines.add(rollbackLine(r));
            }
            if (bars.size() < 60) {
                lines.add("⚠️ 数据不足，无法判断市场周期");
                return String.join("\n", lines);
            }

            double currentClose = close(bars.get(bars.size() - 1));
            double ma60 = tailMean(bars, 60);
            double ma120 = bars.size() >= 120 ? tailMean(bars, 120) : ma60;
            double ma250 = bars.size() >= 250 ? tailMean(bars, 250) : ma120;

            double yearHigh = bars.stream().mapToDouble(k -> k.high().doubleValue()).max().orElse(0);
            double yearLow = bars.stream().mapToDouble(k -> k.low().doubleValue()).min().orElse(0);
            double position = yearHigh != yearLow ? (currentClose - yearLow) / (yearHigh - yearLow) * 100 : 50;

            String cycle;
            if (currentClose > ma60 && ma60 > ma120 && ma120 > ma250) {
                cycle = "价格位于多头排列区间 🐂";
            } else if (currentClose < ma60 && ma60 < ma120 && ma120 < ma250) {
                cycle = "价格位于空头排列区间 🐻";
            } else if (currentClose > ma60 && currentClose > ma120) {
                cycle = "价格位于短中期均线上方区间 📈";
            } else if (currentClose < ma60 && currentClose < ma120) {
                cycle = "价格位于短中期均线下方区间 📉";
            } else {
                cycle = "价格处于均线交错区间 📊";
            }

            lines.add("  🎯 规则识别区间: " + cycle);
            lines.add(String.format(LC, "  📍 年内位置: %.1f%% (0%%=年内低点, 100%%=年内高点)", position));
            lines.add("  ℹ️ 该结果为基于均线关系与年内位置的规则识别，不代表趋势确认。");
            lines.add("");
            lines.add("【均线系统】");
            lines.add(String.format(LC, "  • 当前价格: %.2f", currentClose));
            lines.add(String.format(LC, "  • MA60: %.2f (%s)", ma60, currentClose > ma60 ? "↑" : "↓"));
            lines.add(String.format(LC, "  • MA120: %.2f (%s)", ma120, currentClose > ma120 ? "↑" : "↓"));
            lines.add(String.format(LC, "  • MA250: %.2f (%s)", ma250, currentClose > ma250 ? "↑" : "↓"));
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("市场周期判断失败", e);
            return "❌ 市场周期判断失败: " + e.getMessage();
        }
    }

    // ===== ⑤ getIndexTechnical =====

    @Tool(description = "获取上证指数技术指标分析：MACD/RSI/KDJ 三指标数值、信号规则标签与偏上偏下计数")
    public String getIndexTechnical(
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate,
            @ToolParam(required = false, description = "回看交易日数，默认 60") Integer lookbackDays) {
        int lookback = lookbackDays == null || lookbackDays < 1 ? 60 : lookbackDays;
        log.info("指数技术指标分析: date={}, lookback={}", tradeDate, lookback);
        try {
            TradingDayResolver.Resolution r = resolveTradeDate(tradeDate);
            List<KlineRecord> bars = indexDaily("000001.SH", r.effective().minusDays(lookback + 30), r.effective());

            List<String> lines = new ArrayList<>(List.of(
                    "",
                    "📉 指数技术指标分析",
                    "=".repeat(50),
                    "📅 日期: " + r.display(),
                    ""));
            if (!r.effective().equals(r.requested())) {
                lines.add(rollbackLine(r));
                lines.add("");
            }
            if (bars.size() < 30) {
                lines.add("⚠️ 数据不足，无法计算技术指标");
                return String.join("\n", lines);
            }

            double[] close = bars.stream().mapToDouble(IndexTools::close).toArray();
            double[] high = bars.stream().mapToDouble(k -> k.high().doubleValue()).toArray();
            double[] low = bars.stream().mapToDouble(k -> k.low().doubleValue()).toArray();

            var macd = Indicators.macd(close);
            double[] rsi = Indicators.wilderRsi(close, 14);
            var kdj = Indicators.kdj(high, low, close);
            int last = close.length - 1;

            lines.add("【上证指数 技术指标】");
            lines.add("");
            lines.add("📊 MACD 指标:");
            lines.add(String.format(LC, "  • DIF: %.2f", macd.dif()[last]));
            lines.add(String.format(LC, "  • DEA: %.2f", macd.dea()[last]));
            lines.add(String.format(LC, "  • MACD柱: %.2f", macd.hist()[last]));

            String macdSignal;
            if (macd.dif()[last] > macd.dea()[last]) {
                macdSignal = macd.dif()[last] > 0
                        ? "DIF高于DEA，且位于零轴上方 📈" : "DIF高于DEA，但仍位于零轴下方 🔄";
            } else {
                macdSignal = macd.dif()[last] < 0
                        ? "DIF低于DEA，且位于零轴下方 📉" : "DIF低于DEA，但仍位于零轴上方 ⚠️";
            }
            lines.add("  • 信号: " + macdSignal);

            lines.add("");
            lines.add("📊 RSI 指标:");
            lines.add(String.format(LC, "  • RSI(14): %.2f", rsi[last]));
            String rsiSignal;
            if (rsi[last] > 80) {
                rsiSignal = "处于80以上区间，数值偏高 🔴";
            } else if (rsi[last] > 70) {
                rsiSignal = "处于70-80区间，接近高位 📈";
            } else if (rsi[last] > 50) {
                rsiSignal = "处于50-70区间，位于强弱分界线上方 📊";
            } else if (rsi[last] > 30) {
                rsiSignal = "处于30-50区间，位于强弱分界线下方 📉";
            } else if (rsi[last] > 20) {
                rsiSignal = "处于20-30区间，接近低位 📉";
            } else {
                rsiSignal = "处于20以下区间，数值偏低 🟢";
            }
            lines.add("  • 信号: " + rsiSignal);

            lines.add("");
            lines.add("📊 KDJ 指标:");
            lines.add(String.format(LC, "  • K: %.2f", kdj.k()[last]));
            lines.add(String.format(LC, "  • D: %.2f", kdj.d()[last]));
            lines.add(String.format(LC, "  • J: %.2f", kdj.j()[last]));
            String kdjSignal;
            if (kdj.k()[last] > kdj.d()[last] && kdj.j()[last] > 80) {
                kdjSignal = "K高于D，J值处于80以上区间 ⚠️";
            } else if (kdj.k()[last] > kdj.d()[last]) {
                kdjSignal = "K高于D，短线排列偏上 📈";
            } else if (kdj.k()[last] < kdj.d()[last] && kdj.j()[last] < 20) {
                kdjSignal = "K低于D，J值处于20以下区间 🔄";
            } else {
                kdjSignal = "K低于D，短线排列偏下 📉";
            }
            lines.add("  • 信号: " + kdjSignal);

            lines.add("");
            lines.add("【指标规则标签】");
            int upper = 0;
            int lower = 0;
            if (macd.dif()[last] > macd.dea()[last]) {
                upper++;
            } else {
                lower++;
            }
            if (rsi[last] > 50) {
                upper++;
            } else {
                lower++;
            }
            if (kdj.k()[last] > kdj.d()[last]) {
                upper++;
            } else {
                lower++;
            }
            lines.add("  • 偏上规则标签数量: " + upper + "/3");
            lines.add("  • 偏下规则标签数量: " + lower + "/3");
            lines.add("  • 说明: 以上标签仅描述指标当前规则位置，不等同于市场结论");
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("指数技术指标分析失败", e);
            return "❌ 指数技术指标分析失败: " + e.getMessage();
        }
    }

    // ===== ⑥ getSectorData（板块反查=东财） =====

    @Tool(description = "分析目标股票所属板块的整体表现：所属行业与板块近20日区间涨跌幅排行（最多10个板块）")
    public String getSectorData(
            @ToolParam(description = "股票代码（A股6位数字）") String ticker,
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate,
            @ToolParam(required = false, description = "回看交易日数，默认 20") Integer lookbackDays) {
        int lookback = lookbackDays == null || lookbackDays < 1 ? 20 : lookbackDays;
        log.info("板块表现分析: ticker={}, date={}, lookback={}", ticker, tradeDate, lookback);
        try {
            String code = ticker.trim().replaceAll("\\.(SZ|SH|BJ|sz|sh|bj)$", "");
            String industry = stockRepo.findById(code)
                    .map(info -> info.getIndustry())
                    .filter(name -> name != null && !name.isBlank())
                    .orElse(null);
            if (industry == null) {
                return "⚠️ 无法获取股票 " + ticker + " 的行业信息";
            }

            TradingDayResolver.Resolution r = resolveTradeDate(tradeDate);
            LocalDate start = r.effective().minusDays(lookback + 10);

            List<String> lines = new ArrayList<>(List.of(
                    "📊 板块表现分析报告",
                    "=".repeat(50),
                    "🎯 目标股票: " + ticker,
                    "🏭 所属行业: " + industry,
                    "📅 分析日期: " + tradeDate,
                    "📆 回看周期: " + lookback + " 交易日",
                    ""));

            List<EastmoneySectorProvider.StockSector> sectors = sectorProvider.stockSectors(
                    EastmoneyDataProvider.toSecid(code));
            if (sectors.isEmpty()) {
                return String.join("\n", lines);
            }

            lines.add("📌 所属板块数: " + sectors.size() + " 个");
            lines.add("");
            lines.add("【板块涨跌幅排行】");

            record Perf(String code, String name, double periodPct, double todayPct) {
            }
            List<Perf> performance = new ArrayList<>();
            for (EastmoneySectorProvider.StockSector sector : sectors.stream().limit(10).toList()) {
                List<KlineRecord> bars = eastmoneyProvider.fetchKlinesBySecid(
                        "90." + sector.code(), lookback + 20, 101);
                List<KlineRecord> window = new ArrayList<>(bars.stream()
                        .filter(k -> !k.tradeDate().isBefore(start) && !k.tradeDate().isAfter(r.effective()))
                        .toList());
                window.sort(Comparator.comparing(KlineRecord::tradeDate));
                if (window.size() < 2) {
                    continue;
                }
                double first = close(window.get(0));
                double last = close(window.get(window.size() - 1));
                double periodPct = first == 0 ? 0 : (last - first) / first * 100;
                double todayPct = sector.changePct() != null ? sector.changePct().doubleValue() : 0;
                performance.add(new Perf(sector.code(), sector.name(),
                        Math.round(periodPct * 100) / 100.0, Math.round(todayPct * 100) / 100.0));
            }

            performance.sort(Comparator.comparingDouble(Perf::periodPct).reversed());
            int i = 1;
            for (Perf sp : performance) {
                String trendIcon = sp.periodPct() > 0 ? "📈" : "📉";
                lines.add(String.format(LC, "  %d. %s: %s %+.2f%% (今日: %+.2f%%)",
                        i++, sp.name(), trendIcon, sp.periodPct(), sp.todayPct()));
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("板块表现分析失败", e);
            return "❌ 板块表现分析失败: " + e.getMessage();
        }
    }

    // ===== ⑦ getChinaMarketOverview =====

    @Tool(description = "获取中国股市主要指数行情概览（上证/深证成指/创业板指/科创50）：最新收盘、涨跌与成交额")
    public String getChinaMarketOverview(
            @ToolParam(description = "当前日期，格式 YYYY-MM-DD") String currDate) {
        log.info("中国市场概览: date={}", currDate);
        try {
            LocalDate requested = LocalDate.parse(currDate.split(" ")[0].trim());
            List<String> results = new ArrayList<>();
            List<String> actualDates = new ArrayList<>();

            for (Map.Entry<String, String> entry : OVERVIEW_INDICES.entrySet()) {
                try {
                    List<KlineRecord> bars = tencentProvider.fetchKlineDataBySecid(
                            tencentCode(entry.getKey()), 12, 101);
                    bars.sort(Comparator.comparing(KlineRecord::tradeDate));
                    List<LocalDate> datesDescending = bars.stream()
                            .map(KlineRecord::tradeDate)
                            .sorted(Comparator.reverseOrder())
                            .toList();
                    Optional<KlineRecord> latest = TradingDays.mostRecentTradingDay(requested, datesDescending)
                            .flatMap(d -> bars.stream().filter(k -> k.tradeDate().equals(d)).findFirst());
                    if (latest.isPresent()) {
                        KlineRecord k = latest.get();
                        String tradeDateStr = k.tradeDate().format(DATE);
                        actualDates.add(tradeDateStr);
                        double close = close(k);
                        double prev = prevClose(bars, k.tradeDate());
                        double change = close - prev;
                        double pctChg = prev != 0 ? change / prev * 100 : 0;
                        String sign = change > 0 ? "+" : "";
                        double volWanShou = k.volume() == null ? 0 : k.volume() / 1e4;
                        double amountYi = k.amount() == null ? 0 : k.amount().doubleValue() / 1e8;

                        results.add("### " + entry.getValue() + " (" + entry.getKey() + ")\n"
                                + "- **日期**: " + tradeDateStr
                                + (tradeDateStr.equals(currDate) ? "" : " (注：" + currDate
                                        + " 无数据，使用最近交易日 " + tradeDateStr + ")") + "\n"
                                + String.format(LC, "- **收盘**: %.2f\n", close).trim() + "\n"
                                + String.format(LC, "- **涨跌**: %s%.2f (%s%.2f%%)", sign, change, sign, pctChg) + "\n"
                                + String.format(LC, "- **成交量**: %.2f 万手", volWanShou) + "\n"
                                + String.format(LC, "- **成交额**: %.2f 亿元", amountYi) + "\n");
                    } else {
                        results.add("### " + entry.getValue() + " (" + entry.getKey() + ")\n- 暂无数据（请求日期：" + currDate + "）");
                    }
                } catch (Exception e) {
                    log.error("获取指数 {} 失败", entry.getValue(), e);
                    results.add("### " + entry.getValue() + " (" + entry.getKey() + ")\n- 获取失败: " + e.getMessage());
                }
            }

            String dateNote = "";
            if (!actualDates.isEmpty() && actualDates.stream().distinct().count() == 1) {
                String actual = actualDates.get(0);
                dateNote = actual.equals(currDate) ? "" : "（请求日期：" + currDate + "，实际使用：" + actual + "）";
            }

            return "# 中国市场概览\n"
                    + "**分析基准日期**: " + currDate + dateNote + "\n\n"
                    + "## 📉 主要指数表现\n"
                    + String.join("\n", results) + "\n\n"
                    + "---\n"
                    + "*数据来源: 东方财富/腾讯行情*\n";
        } catch (Exception e) {
            log.error("中国市场概览失败", e);
            return "❌ 中国市场概览失败: " + e.getMessage();
        }
    }

    private static double prevClose(List<KlineRecord> bars, LocalDate tradeDate) {
        KlineRecord prev = null;
        for (KlineRecord k : bars) {
            if (k.tradeDate().equals(tradeDate)) {
                break;
            }
            prev = k;
        }
        return prev == null ? close(bars.get(bars.size() - 1)) : close(prev);
    }
}
