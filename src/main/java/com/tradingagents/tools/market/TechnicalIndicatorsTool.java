package com.tradingagents.tools.market;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import com.tradingagents.tools.support.Indicators;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 统一技术指标工具。指标名沿用 stockstats 命名语义（macd/macds/macdh、rsi_14、kdjk/kdjd/kdjj、boll/boll_ub/boll_lb），
 * kdj 简写展开为三线；指标数值取窗口最后一根 K 线，附前一日对比方向与状态标注。
 */
@Component
@ToolCatalog(category = "market", dataSource = DataSourceHandling.SELF_CONTAINED, timeout = TimeoutTier.NORMAL)
public class TechnicalIndicatorsTool {

    private static final Logger log = LoggerFactory.getLogger(TechnicalIndicatorsTool.class);
    private static final Locale LC = Locale.US;

    private final EastmoneyDataProvider eastmoneyProvider;

    public TechnicalIndicatorsTool(EastmoneyDataProvider eastmoneyProvider) {
        this.eastmoneyProvider = eastmoneyProvider;
    }

    @Tool(description = "获取股票的各类技术指标（MACD, RSI, KDJ, BOLL 等），指标名如 'macd,rsi_14,boll,kdj'，kdj 自动展开为 kdjk/kdjd/kdjj 三线")
    public String getTechnicalIndicators(
            @ToolParam(description = "股票代码（A股6位数字）") String ticker,
            @ToolParam(description = "技术指标列表，逗号分隔，如 'macd,rsi_14,boll,kdj'") String indicators,
            @ToolParam(required = false, description = "开始日期 YYYY-MM-DD，默认结束日期前 365 天") String startDate,
            @ToolParam(required = false, description = "结束日期 YYYY-MM-DD，默认今天") String endDate) {
        String end = endDate == null || endDate.isBlank() ? LocalDate.now().toString() : endDate;
        String start = startDate == null || startDate.isBlank()
                ? LocalDate.parse(end).minusDays(365).toString() : startDate;
        String original = ticker;
        String code = ticker.trim().replaceAll("\\.(SZ|SH|BJ|sz|sh|bj)$", "");
        log.info("技术指标分析: ticker={} ({} -> {}), indicators={}", code, start, end, indicators);
        try {
            List<KlineRecord> fetched = eastmoneyProvider.fetchKlinesBySecid(
                    EastmoneyDataProvider.toSecid(code),
                    (int) ChronoUnit.DAYS.between(LocalDate.parse(start), LocalDate.now()) + 5, 101, 0);
            List<KlineRecord> bars = new ArrayList<>(fetched.stream()
                    .filter(k -> !k.tradeDate().isBefore(LocalDate.parse(start))
                            && !k.tradeDate().isAfter(LocalDate.parse(end)))
                    .toList());
            bars.sort(Comparator.comparing(KlineRecord::tradeDate));
            if (bars.isEmpty()) {
                return "❌ 无法获取股票 " + code + " 的历史数据，无法计算技术指标。";
            }

            List<String> names = new ArrayList<>();
            for (String ind : indicators.split(",")) {
                String name = ind.strip().toLowerCase();
                if (name.isEmpty()) {
                    continue;
                }
                if (name.equals("kdj")) {
                    names.add("kdjk");
                    names.add("kdjd");
                    names.add("kdjj");
                } else {
                    names.add(name);
                }
            }

            int last = bars.size() - 1;
            List<String> lines = new ArrayList<>();
            lines.add("## " + original + " 技术指标分析");
            lines.add("日期范围: " + start + " 至 " + end);
            lines.add("");
            lines.add("### 最新数据 (" + bars.get(last).tradeDate() + ")");
            lines.add(String.format(LC, "收盘价: %.2f", bars.get(last).close().doubleValue()));

            double[] close = bars.stream().mapToDouble(k -> k.close().doubleValue()).toArray();
            double[] high = bars.stream().mapToDouble(k -> k.high().doubleValue()).toArray();
            double[] low = bars.stream().mapToDouble(k -> k.low().doubleValue()).toArray();
            Indicators.Macd macd = Indicators.macd(close);
            double[] rsi = Indicators.stockstatsRsi(close, 14);
            Indicators.Kdj kdj = Indicators.kdj(high, low, close);
            Indicators.Boll boll = Indicators.boll(close, 20, 2);

            for (String ind : names) {
                try {
                    double[] series = seriesFor(ind, macd, rsi, kdj, boll);
                    double val = series[last];
                    lines.add("- **" + ind + "**: " + fmt4(val) + " " + trend(series, last));

                    if (ind.contains("rsi")) {
                        String status = "中性";
                        if (val > 70) {
                            status = "超买 ⚠️";
                        } else if (val < 30) {
                            status = "超卖 💎";
                        }
                        lines.add("  - 状态: " + status);
                    } else if (ind.equals("macd")) {
                        lines.add("  - Signal: " + fmt4(macd.dea()[last]));
                        lines.add("  - Hist: " + fmt4(macd.hist()[last]));
                        if (macd.hist()[last] > 0 && macd.hist()[last - 1] <= 0) {
                            lines.add("  - 信号: 金叉（正向动能信号）📈");
                        } else if (macd.hist()[last] < 0 && macd.hist()[last - 1] >= 0) {
                            lines.add("  - 信号: 死叉（负向动能信号）📉");
                        }
                    }
                } catch (Exception e) {
                    lines.add("- " + ind + ": 计算失败 (" + e.getMessage() + ")");
                }
            }
            return String.join("\n", lines);
        } catch (Exception e) {
            log.error("技术指标计算失败", e);
            return "❌ 技术指标计算发生错误: " + e.getMessage();
        }
    }

    /** stockstats 命名 → 指标序列 */
    private static double[] seriesFor(String ind, Indicators.Macd macd, double[] rsi,
                                      Indicators.Kdj kdj, Indicators.Boll boll) {
        return switch (ind) {
            case "macd" -> macd.dif();
            case "macds" -> macd.dea();
            case "macdh" -> macd.hist();
            case "rsi_14", "rsi" -> rsi;
            case "kdjk" -> kdj.k();
            case "kdjd" -> kdj.d();
            case "kdjj" -> kdj.j();
            case "boll" -> boll.mid();
            case "boll_ub" -> boll.upper();
            case "boll_lb" -> boll.lower();
            default -> throw new IllegalArgumentException("指标暂不支持: " + ind);
        };
    }

    /** 前一日对比方向 */
    private static String trend(double[] series, int last) {
        if (last < 1) {
            return "";
        }
        double prev = series[last - 1];
        double val = series[last];
        if (Double.isNaN(val) || Double.isNaN(prev)) {
            return "-";
        }
        if (val > prev) {
            return "↑";
        }
        if (val < prev) {
            return "↓";
        }
        return "-";
    }

    /** NaN 显示为小写 nan（格式化风格） */
    private static String fmt4(double v) {
        return Double.isNaN(v) ? "nan" : String.format(LC, "%.4f", v);
    }
}
