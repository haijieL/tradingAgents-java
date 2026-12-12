package com.tradingagents.tools.market;

import com.tradingagents.data.entity.KlineDaily;
import com.tradingagents.data.repository.KlineDailyRepository;
import com.tradingagents.data.repository.StockInfoRepository;
import com.tradingagents.data.service.MarketDataService;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import com.tradingagents.tools.support.Indicators;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A股市场数据工具：多级别 K 线 + 技术指标信号 + 量价的技术分析报告
 * （K线行情 + MA/MACD/RSI/BOLL 指标 + 均线/MACD 确定性结论 + 价格统计与成交量明细）。
 * 日期语义：请求日当天数据未定型时回退最近完整日线并附日期说明。
 */
@Component
@ToolCatalog(category = "market", dataSource = DataSourceHandling.PARTIAL, timeout = TimeoutTier.SLOW)
public class ChinaMarketDataTool {

    private static final Logger log = LoggerFactory.getLogger(ChinaMarketDataTool.class);
    private static final int DISPLAY_ROWS = 5;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final Locale LC = Locale.US;

    /** A股：纯 6 位数字（带后缀的由 stripExchangeSuffix 归一后再判定） */
    private static final Pattern CHINA_A = Pattern.compile("^\\d{6}$");

    private final MarketDataService marketDataService;
    private final KlineDailyRepository dailyRepo;
    private final StockInfoRepository stockRepo;
    private final int lookbackDays;

    public ChinaMarketDataTool(MarketDataService marketDataService,
                               KlineDailyRepository dailyRepo,
                               StockInfoRepository stockRepo,
                               @Value("${trading.analysis.market-lookback-days:30}") int lookbackDays) {
        this.marketDataService = marketDataService;
        this.dailyRepo = dailyRepo;
        this.stockRepo = stockRepo;
        this.lookbackDays = lookbackDays;
    }

    @Tool(description = "获取A股股票市场数据和技术指标，返回K线数据、MA/MACD/RSI/BOLL技术指标、均线方向结论和基础行情快照。"
            + "系统会自动扩展日期范围以覆盖回溯天数，你只需要把当前分析日期同时作为 start_date 和 end_date 传入即可，无需手动计算历史日期")
    public String getStockMarketDataUnified(
            @ToolParam(description = "股票代码（A股6位数字，如 600519；也兼容 600519.SH 等带后缀写法）") String ticker,
            @ToolParam(description = "开始日期，格式 YYYY-MM-DD。传递当前分析日期即可，系统会自动扩展") String startDate,
            @ToolParam(description = "结束日期，格式 YYYY-MM-DD。通常与 start_date 相同，传递当前分析日期即可") String endDate) {

        String originalTicker = ticker;
        String normalized = stripExchangeSuffix(ticker);
        if (!normalized.equals(originalTicker)) {
            log.info("[统一市场工具] 标准化股票代码: {} -> {}", originalTicker, normalized);
        }
        log.info("[统一市场工具] 分析股票: {}", normalized);

        try {
            if (!CHINA_A.matcher(normalized).matches()) {
                // 数据源仅覆盖 A 股，其余市场走各自的失败段
                String section = sectionName(normalized);
                return wrapper(normalized, marketName(normalized), currencyName(normalized),
                        currencySymbol(normalized), startDate, endDate,
                        "## " + section + "\n获取失败: 本项目未接入该市场数据源");
            }

            String requestedStartDate = normalizeTradeDate(startDate);
            String requestedEndDate = normalizeTradeDate(endDate);

            // JIT 新鲜度：库内日线陈旧或不足时触发东财同步（冷却保护在 MarketDataService 内）
            marketDataService.ensureKlineData(normalized, Math.max(lookbackDays, 60));

            LocalDate requestedEnd = LocalDate.parse(requestedEndDate);
            ResolvedDate resolved = resolveActualDataDate(normalized, requestedEnd);
            LocalDate effectiveEnd = resolved.effective();
            LocalDate effectiveStart = requestedEnd.equals(LocalDate.parse(requestedStartDate))
                    ? effectiveEnd : LocalDate.parse(requestedStartDate);

            String stockData = buildChinaStockData(normalized, effectiveStart, effectiveEnd, requestedEnd);
            List<String> dateContextLines = new ArrayList<>();
            dateContextLines.add("**请求分析日期**: " + requestedEndDate);
            if (resolved.actualDate() != null) {
                dateContextLines.add("**实际数据日期**: " + DATE.format(resolved.actualDate()));
            }
            if (resolved.note() != null) {
                dateContextLines.add("**日期说明**: " + resolved.note());
            }

            String section = "## A股市场数据\n" + String.join("\n", dateContextLines)
                    + "\n\n" + stockData;
            return wrapper(normalized, "中国A股", "人民币", "¥", startDate, endDate, section);
        } catch (Exception e) {
            log.error("[统一市场工具] 执行失败: {}", e.getMessage(), e);
            return "统一市场数据工具执行失败: " + e.getMessage();
        }
    }

    private String wrapper(String ticker, String marketName, String currencyName, String currencySymbol,
                           String startDate, String endDate, String section) {
        return "# " + ticker + " 市场数据分析\n\n"
                + "**股票类型**: " + marketName + "\n"
                + "**货币**: " + currencyName + " (" + currencySymbol + ")\n"
                + "    **请求分析期间**: " + startDate + " 至 " + endDate + "\n\n"
                + section + "\n\n"
                + "---\n"
                + "*数据来源: 根据股票类型自动选择最适合的数据源*\n";
    }

    // ===== 窗口与报告构建 =====

    /**
     * 窗口 = end 向前 lookbackDays 自然日（未来日期钳为今天），取本地日线按升序格式化。
     * 数据获取失败输出统一错误文本。
     */
    private String buildChinaStockData(String code, LocalDate start, LocalDate end, LocalDate requestedEnd) {
        try {
            LocalDate target = end.isAfter(LocalDate.now()) ? LocalDate.now() : end;
            LocalDate windowStart = target.minusDays(lookbackDays);
            List<KlineDaily> recent = dailyRepo.findRecentByCode(code, Math.max(lookbackDays * 2, 60));
            List<KlineDaily> bars = new ArrayList<>();
            for (KlineDaily k : recent) {
                LocalDate d = k.getTradeDate();
                if (!d.isBefore(windowStart) && !d.isAfter(target)) {
                    bars.add(k);
                }
            }
            bars.sort(java.util.Comparator.comparing(KlineDaily::getTradeDate));
            if (bars.isEmpty()) {
                return "❌ 获取" + code + "股票数据失败: 无可用K线数据";
            }
            String stockName = stockRepo.findById(code)
                    .map(info -> info.getName())
                    .filter(name -> name != null && !name.isBlank())
                    .orElse("股票" + code);
            List<Bar> barList = bars.stream().map(ChinaMarketDataTool::toBar).toList();
            return formatStockDataResponse(stockName, barList, code, start.format(DATE), end.format(DATE),
                    requestedEnd.format(DATE));
        } catch (Exception e) {
            log.error("[统一接口] 获取股票数据失败: {}", e.getMessage(), e);
            return "❌ 获取" + code + "股票数据失败: " + e.getMessage();
        }
    }

    private record ResolvedDate(LocalDate effective, LocalDate actualDate, String note) {
    }

    /**
     * 库内最新日线 >= 请求日 → 原样返回；
     * 否则回退最近完整日线并按交易时段给出日期说明。
     */
    private ResolvedDate resolveActualDataDate(String code, LocalDate requested) {
        List<KlineDaily> latest = dailyRepo.findRecentByCode(code, 1);
        if (latest.isEmpty()) {
            return new ResolvedDate(requested, null, null);
        }
        LocalDate latestDate = latest.get(0).getTradeDate();
        if (!latestDate.isBefore(requested)) {
            return new ResolvedDate(requested, requested, null);
        }

        LocalDateTime now = LocalDateTime.now();
        String note;
        if (requested.equals(now.toLocalDate())) {
            String reason = tradingReason(tradingStatus(now.toLocalTime()));
            note = "请求分析日期为 " + DATE.format(requested) + "，但" + reason + "；"
                    + "以下价格与技术指标以最近已完成交易日 " + DATE.format(latestDate) + " 为准。";
        } else {
            note = "请求分析日期为 " + DATE.format(requested) + "，但工具可用的最近完整日线数据截至 "
                    + DATE.format(latestDate) + "；以下价格与技术指标以 " + DATE.format(latestDate) + " 为准。";
        }
        return new ResolvedDate(latestDate, latestDate, note);
    }

    /** 交易日状态：周末 closed + 五时段 */
    static String tradingStatus(LocalTime t, java.time.DayOfWeek dayOfWeek) {
        if (dayOfWeek.getValue() > 5) {
            return "closed";
        }
        if (!t.isBefore(LocalTime.of(9, 0)) && t.isBefore(LocalTime.of(9, 30))) {
            return "pre_market";
        }
        if (!t.isBefore(LocalTime.of(9, 30)) && !t.isAfter(LocalTime.of(11, 30))) {
            return "morning_session";
        }
        if (t.isAfter(LocalTime.of(11, 30)) && t.isBefore(LocalTime.of(13, 0))) {
            return "noon_break";
        }
        if (!t.isBefore(LocalTime.of(13, 0)) && !t.isAfter(LocalTime.of(15, 0))) {
            return "afternoon_session";
        }
        if (t.isAfter(LocalTime.of(15, 0)) && !t.isAfter(LocalTime.of(15, 30))) {
            return "after_market";
        }
        return "closed";
    }

    static String tradingReason(String status) {
        return switch (status) {
            case "pre_market" -> "当前处于盘前时段，尚未形成当日日线数据";
            case "morning_session" -> "当前处于交易时段，当日日线尚未收盘定型";
            case "noon_break" -> "当前处于午间休市，当日日线尚未收盘定型";
            case "afternoon_session" -> "当前处于交易时段，当日日线尚未收盘定型";
            case "after_market" -> "当前处于盘后缓冲期，当日日线数据可能尚未完成落库";
            default -> "当前请求日期暂无完整日线数据";
        };
    }

    private String tradingStatus(LocalTime t) {
        return tradingStatus(t, LocalDate.now().getDayOfWeek());
    }

    // ===== 报告格式化 =====

    record Bar(double open, double high, double low, double close, long volume, String date) {
    }

    static Bar toBar(KlineDaily k) {
        return new Bar(k.getOpen().doubleValue(), k.getHigh().doubleValue(), k.getLow().doubleValue(),
                k.getClose().doubleValue(), k.getVolume() == null ? 0L : k.getVolume(),
                k.getTradeDate().format(DATE));
    }

    static String formatStockDataResponse(String stockName, List<Bar> bars, String symbol, String startDate,
                                          String endDate, String requestedEndDate) {
        int n = bars.size();
        double[] close = new double[n];
        double[] high = new double[n];
        double[] low = new double[n];
        for (int i = 0; i < n; i++) {
            close[i] = bars.get(i).close();
            high[i] = bars.get(i).high();
            low[i] = bars.get(i).low();
        }

        double[] ma5 = Indicators.rollingMeanMin1(close, 5);
        double[] ma10 = Indicators.rollingMeanMin1(close, 10);
        double[] ma20 = Indicators.rollingMeanMin1(close, 20);
        double[] ma60 = Indicators.rollingMeanMin1(close, 60);

        // 中国式 RSI：ewm(com=N-1, adjust=True)，avgLoss=0 处 RS 为 NaN → RSI 为 NaN
        double[] rsi6 = chinaRsi(close, 6);
        double[] rsi12 = chinaRsi(close, 12);
        double[] rsi24 = chinaRsi(close, 24);
        // 国际参考 RSI14：简单移动平均比值
        double[] rsi14 = simpleRsi(close, 14);

        var macd = Indicators.macd(close);
        double[] bollMid = Indicators.rollingMeanMin1(close, 20);
        double[] bollStd = Indicators.rollingStdMin1(close, 20);
        double[] bollUpper = new double[n];
        double[] bollLower = new double[n];
        for (int i = 0; i < n; i++) {
            bollUpper[i] = bollMid[i] + 2 * bollStd[i];
            bollLower[i] = bollMid[i] - 2 * bollStd[i];
        }

        int latest = n - 1;
        int displayFrom = Math.max(0, n - DISPLAY_ROWS);
        String latestTradeDate = bars.get(latest).date();

        double latestPrice = close[latest];
        double prevClose = n > 1 ? close[latest - 1] : latestPrice;
        double change = latestPrice - prevClose;
        double changePct = prevClose != 0 ? change / prevClose * 100 : 0;

        StringBuilder r = new StringBuilder();
        r.append(String.format(LC, "📊 %s(%s) - 技术分析数据\n", stockName, symbol));
        r.append(String.format(LC, "请求分析日期: %s\n", requestedEndDate));
        r.append(String.format(LC, "实际数据日期: %s\n", latestTradeDate));
        if (!latestTradeDate.equals(requestedEndDate)) {
            r.append(String.format(LC, "日期说明: 请求分析日期 %s 暂无完整日线数据，以下价格与技术指标以 %s 为准\n",
                    requestedEndDate, latestTradeDate));
        }
        r.append(String.format(LC, "数据期间: %s 至 %s\n", startDate, endDate));
        r.append(String.format(LC, "数据条数: %d条 (展示最近%d个交易日)\n\n", n, DISPLAY_ROWS));

        r.append(String.format(LC, "💰 最新价格: ¥%.2f\n", latestPrice));
        r.append(String.format(LC, "📈 涨跌额: %+.2f (%+.2f%%)\n\n", change, changePct));

        r.append("📊 移动平均线 (MA):\n");
        appendMa(r, "MA5", "MA5 ", latestPrice, ma5[latest]);
        appendMa(r, "MA10", "MA10", latestPrice, ma10[latest]);
        appendMa(r, "MA20", "MA20", latestPrice, ma20[latest]);
        appendMa(r, "MA60", "MA60", latestPrice, ma60[latest]);
        r.append('\n');

        r.append("📐 均线方向结论（工具端确定性计算）:\n");
        MaConclusion ma5c = computeMaConclusion(close, ma5);
        MaConclusion ma10c = computeMaConclusion(close, ma10);
        MaConclusion ma20c = computeMaConclusion(close, ma20);
        MaConclusion ma60c = computeMaConclusion(close, ma60);
        appendMaConclusion(r, "MA5", ma5c);
        appendMaConclusion(r, "MA10", ma10c);
        appendMaConclusion(r, "MA20", ma20c);
        appendMaConclusion(r, "MA60", ma60c);
        r.append('\n');

        r.append("🧾 MACHINE_READABLE_MA_CONCLUSIONS:\n");
        appendMachineMa(r, "ma5", ma5c);
        appendMachineMa(r, "ma10", ma10c);
        appendMachineMa(r, "ma20", ma20c);
        appendMachineMa(r, "ma60", ma60c);
        r.append('\n');

        r.append("📈 MACD指标:\n");
        r.append(String.format(LC, "   DIF:  %.3f\n", macd.dif()[latest]));
        r.append(String.format(LC, "   DEA:  %.3f\n", macd.dea()[latest]));
        r.append(String.format(LC, "   MACD: %.3f", macd.hist()[latest]));
        r.append(macd.hist()[latest] > 0 ? " (多头 ↑)\n" : " (空头 ↓)\n");

        String crossSignal = "样本不足";
        String difDeaRelation = "未知";
        String histTrend = "样本不足";
        if (n > 1) {
            double prevDif = macd.dif()[latest - 1];
            double prevDea = macd.dea()[latest - 1];
            double currDif = macd.dif()[latest];
            double currDea = macd.dea()[latest];
            double prevHist = macd.hist()[latest - 1];
            double currHist = macd.hist()[latest];

            difDeaRelation = currDif > currDea ? "DIF>DEA" : (currDif < currDea ? "DIF<DEA" : "DIF=DEA");
            histTrend = currHist > prevHist ? "柱状图走强" : (currHist < prevHist ? "柱状图走弱" : "柱状图持平");
            crossSignal = prevDif <= prevDea && currDif > currDea ? "金叉"
                    : (prevDif >= prevDea && currDif < currDea ? "死叉" : "无交叉");
        }
        r.append(String.format(LC, "   MACD交叉识别: %s; 当前关系: %s; 柱状图变化: %s\n\n",
                crossSignal, difDeaRelation, histTrend));
        r.append("🧾 MACHINE_READABLE_MACD_CONCLUSIONS:\n");
        r.append(String.format(LC,
                "   macd.cross_signal=%s;macd.dif_dea_relation=%s;macd.hist_trend=%s;"
                        + "macd.dif=%.6f;macd.dea=%.6f;macd.hist=%.6f\n\n",
                crossSignal, difDeaRelation, histTrend,
                macd.dif()[latest], macd.dea()[latest], macd.hist()[latest]));

        double rsi6v = rsi6[latest];
        double rsi12v = rsi12[latest];
        double rsi24v = rsi24[latest];
        r.append("📉 RSI指标 (同花顺风格):\n");
        appendRsi(r, "RSI6: ", rsi6v);
        appendRsi(r, "RSI12:", rsi12v);
        appendRsi(r, "RSI24:", rsi24v);
        if (rsi6v > rsi12v && rsi12v > rsi24v) {
            r.append("   趋势: 多头排列 ↑\n\n");
        } else if (rsi6v < rsi12v && rsi12v < rsi24v) {
            r.append("   趋势: 空头排列 ↓\n\n");
        } else {
            r.append("   趋势: 震荡整理 ↔\n\n");
        }

        r.append("📊 布林带 (BOLL):\n");
        r.append(String.format(LC, "   上轨: ¥%.2f\n", bollUpper[latest]));
        r.append(String.format(LC, "   中轨: ¥%.2f\n", bollMid[latest]));
        r.append(String.format(LC, "   下轨: ¥%.2f\n", bollLower[latest]));
        double band = bollUpper[latest] - bollLower[latest];
        double position = band != 0 ? (latestPrice - bollLower[latest]) / band * 100 : 0;
        r.append(String.format(LC, "   价格位置: %.1f%%", position));
        if (position >= 80) {
            r.append(" (接近上轨，可能超买 ⚠️)\n\n");
        } else if (position <= 20) {
            r.append(" (接近下轨，可能超卖 ⚠️)\n\n");
        } else {
            r.append(" (中性区域)\n\n");
        }

        double maxHigh = Double.NEGATIVE_INFINITY;
        double minLow = Double.POSITIVE_INFINITY;
        double closeSum = 0;
        for (int i = displayFrom; i < n; i++) {
            maxHigh = Math.max(maxHigh, bars.get(i).high());
            minLow = Math.min(minLow, bars.get(i).low());
            closeSum += bars.get(i).close();
        }
        int displayRows = n - displayFrom;
        r.append(String.format(LC, "📊 价格统计 (最近%d个交易日):\n", DISPLAY_ROWS));
        r.append(String.format(LC, "   最高价: ¥%.2f\n", maxHigh));
        r.append(String.format(LC, "   最低价: ¥%.2f\n", minLow));
        r.append(String.format(LC, "   平均价: ¥%.2f\n", closeSum / displayRows));

        r.append(String.format(LC, "   最近%d日成交量明细:\n", DISPLAY_ROWS));
        double volumeSum = 0;
        for (int i = displayFrom; i < n; i++) {
            Bar bar = bars.get(i);
            r.append(String.format(LC, "      %s: %,d股\n", bar.date(), bar.volume()));
            volumeSum += bar.volume();
        }
        r.append(String.format(LC, "   平均成交量: %,.0f股\n", volumeSum / displayRows));

        return r.toString();
    }

    /** 中国式 RSI：ewm(com=N-1, adjust=True)，avgLoss=0 → NaN；
     * 首位差分为 NaN（pandas diff），ewm 从首个有效差分起算 */
    static double[] chinaRsi(double[] close, int period) {
        int n = close.length;
        double[] gains = new double[n];
        double[] losses = new double[n];
        Arrays.fill(gains, Double.NaN);
        Arrays.fill(losses, Double.NaN);
        for (int i = 1; i < n; i++) {
            double d = close[i] - close[i - 1];
            gains[i] = Math.max(d, 0);
            losses[i] = Math.max(-d, 0);
        }
        double[] avgGain = Indicators.ewmComAdjustTrue(gains, period - 1);
        double[] avgLoss = Indicators.ewmComAdjustTrue(losses, period - 1);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            out[i] = avgLoss[i] == 0 || Double.isNaN(avgLoss[i]) ? Double.NaN
                    : 100 - 100 / (1 + avgGain[i] / avgLoss[i]);
        }
        return out;
    }

    /** 国际参考 RSI14：简单移动平均比值（min_periods=1），avgLoss=0 → NaN */
    private static double[] simpleRsi(double[] close, int window) {
        int n = close.length;
        double[] gains = new double[n];
        double[] losses = new double[n];
        Arrays.fill(gains, Double.NaN);
        Arrays.fill(losses, Double.NaN);
        for (int i = 1; i < n; i++) {
            double d = close[i] - close[i - 1];
            gains[i] = Math.max(d, 0);
            losses[i] = Math.max(-d, 0);
        }
        double[] gainMa = Indicators.rollingMeanMin1(gains, window);
        double[] lossMa = Indicators.rollingMeanMin1(losses, window);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            out[i] = lossMa[i] == 0 || Double.isNaN(lossMa[i]) ? Double.NaN
                    : 100 - 100 / (1 + gainMa[i] / lossMa[i]);
        }
        return out;
    }

    private static void appendMa(StringBuilder r, String label, String padded, double price, double ma) {
        r.append(String.format(LC, "   %s: ¥%.2f", padded, ma));
        r.append(price > ma ? " (价格在" + label + "上方 ↑)\n" : " (价格在" + label + "下方 ↓)\n");
    }

    private static void appendRsi(StringBuilder r, String label, double v) {
        r.append(String.format(LC, "   %s %.2f", label, v));
        if (v >= 80) {
            r.append(" (超买 ⚠️)\n");
        } else if (v <= 20) {
            r.append(" (超卖 ⚠️)\n");
        } else {
            r.append('\n');
        }
    }

    record MaConclusion(int sampleSize, Double slopeAbs, Double slopePctPerDay,
                        String direction, String turningSignal) {
    }

    /**
     * 取末尾 min(5, n) 个有效样本，一次最小二乘拟合斜率，
     * 方向阈值 ±0.02%/日，拐头按前两日差分符号组合判定。
     */
    static MaConclusion computeMaConclusion(double[] close, double[] ma) {
        int n = Math.min(5, ma.length);
        if (n < 2) {
            return new MaConclusion(n, null, null, "样本不足", "样本不足");
        }
        double from = ma.length - n;
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            y[i] = ma[(int) from + i];
        }
        double xm = (n - 1) / 2.0;
        double ym = 0;
        for (double v : y) {
            ym += v;
        }
        ym /= n;
        double sxy = 0;
        double sxx = 0;
        for (int i = 0; i < n; i++) {
            sxy += (i - xm) * (y[i] - ym);
            sxx += (i - xm) * (i - xm);
        }
        double slopeAbs = sxx == 0 ? 0 : sxy / sxx;
        double latestClose = close[close.length - 1];
        double slopePct = latestClose != 0 ? slopeAbs / latestClose * 100 : 0;

        String direction = slopePct > 0.02 ? "上行" : (slopePct < -0.02 ? "下行" : "走平");

        String turning = "未出现拐头";
        if (n >= 3) {
            double prevDiff = y[n - 2] - y[n - 3];
            double currDiff = y[n - 1] - y[n - 2];
            if (prevDiff <= 0 && currDiff > 0) {
                turning = "拐头向上";
            } else if (prevDiff >= 0 && currDiff < 0) {
                turning = "拐头向下";
            } else if (currDiff > 0) {
                turning = "延续上行";
            } else if (currDiff < 0) {
                turning = "延续下行";
            } else {
                turning = "短期走平";
            }
        }
        return new MaConclusion(n, slopeAbs, slopePct, direction, turning);
    }

    private static void appendMaConclusion(StringBuilder r, String label, MaConclusion c) {
        if (c.slopeAbs() != null) {
            r.append(String.format(LC, "   %s斜率: %+.4f/日 (%+.3f%%/日), 方向: %s, 拐头识别: %s, 样本: %d日\n",
                    label, c.slopeAbs(), c.slopePctPerDay(), c.direction(), c.turningSignal(), c.sampleSize()));
        } else {
            r.append(String.format(LC, "   %s斜率: 样本不足，暂无法判断\n", label));
        }
    }

    private static void appendMachineMa(StringBuilder r, String name, MaConclusion c) {
        String slopeAbs = c.slopeAbs() == null ? "null" : String.format(LC, "%.6f", c.slopeAbs());
        String slopePct = c.slopePctPerDay() == null ? "null" : String.format(LC, "%.6f", c.slopePctPerDay());
        r.append(String.format(LC, "   %s.sample_size=%d;%s.slope_abs=%s;%s.slope_pct_per_day=%s;%s.direction=%s;%s.turning_signal=%s\n",
                name, c.sampleSize(), name, slopeAbs, name, slopePct, name, c.direction(), name, c.turningSignal()));
    }

    // ===== 代码与市场识别 =====

    static String stripExchangeSuffix(String ticker) {
        return ticker == null ? "" : ticker.trim().replaceAll("\\.(SZ|SH|BJ|sz|sh|bj)$", "");
    }

    /** 大写后缀形式 */
    static boolean isChinaA(String ticker) {
        String t = ticker == null ? "" : ticker.trim().toUpperCase();
        return t.matches("^\\d{6}$") || t.matches("^\\d{6}\\.(SZ|SH|SS|XSHE|XSHG)$");
    }

    private String sectionName(String ticker) {
        if (isChinaA(ticker)) {
            return "A股市场数据";
        }
        if (ticker.matches("^\\d{4,5}\\.HK$") || ticker.matches("^\\d{4,5}$")) {
            return "港股市场数据";
        }
        if (ticker.matches("^[A-Z]{1,5}$")) {
            return "美股市场数据";
        }
        return "市场数据";
    }

    private String marketName(String ticker) {
        if (isChinaA(ticker)) {
            return "中国A股";
        }
        if (ticker.matches("^\\d{4,5}\\.HK$") || ticker.matches("^\\d{4,5}$")) {
            return "港股";
        }
        if (ticker.matches("^[A-Z]{1,5}$")) {
            return "美股";
        }
        return "未知市场";
    }

    private String currencyName(String ticker) {
        return isChinaA(ticker) ? "人民币" : (marketName(ticker).equals("港股") ? "港币" : (marketName(ticker).equals("美股") ? "美元" : "未知"));
    }

    private String currencySymbol(String ticker) {
        return isChinaA(ticker) ? "¥" : (marketName(ticker).equals("港股") ? "HK$" : (marketName(ticker).equals("美股") ? "$" : "?"));
    }

    /** 抽数字，≥8 位转 YYYY-MM-DD */
    static String normalizeTradeDate(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        if (text.isEmpty()) {
            return null;
        }
        String digits = text.replaceAll("[^0-9]", "");
        if (digits.length() >= 8) {
            return digits.substring(0, 4) + "-" + digits.substring(4, 6) + "-" + digits.substring(6, 8);
        }
        return text;
    }
}
