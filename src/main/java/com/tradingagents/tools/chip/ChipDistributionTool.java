package com.tradingagents.tools.chip;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * 筹码分布工具：东财 K 线（不复权，最近 210 根）+ ChipCalculator 本地计算
 *（筹码无 HTTP 接口，官方 CYQCalculator 算法即对该 K 线窗口本地求分布）。
 */
@Component
@ToolCatalog(category = "market", dataSource = DataSourceHandling.SELF_CONTAINED, timeout = TimeoutTier.NORMAL)
public class ChipDistributionTool {

    private static final Logger log = LoggerFactory.getLogger(ChipDistributionTool.class);
    private static final Locale LC = Locale.US;

    /** CYQ 计算窗口：最近 210 根日线 */
    private static final int BARS_LIMIT = 210;

    private final EastmoneyDataProvider eastmoneyProvider;

    public ChipDistributionTool(EastmoneyDataProvider eastmoneyProvider) {
        this.eastmoneyProvider = eastmoneyProvider;
    }

    @Tool(description = "获取股票筹码分布数据，分析获利比例、平均成本和筹码集中度。数据来源：东财 K 线本地计算。")
    public String getChipDistribution(
            @ToolParam(description = "股票代码（A股6位数字）") String ticker,
            @ToolParam(description = "交易日期，格式 YYYY-MM-DD") String tradeDate) {
        log.info("筹码分布分析: ticker={}, date={}", ticker, tradeDate);
        String symbol = ticker.trim().replaceAll("\\.(SZ|SH|BJ|sz|sh|bj)$", "");
        try {
            LocalDate target = LocalDate.parse(tradeDate.split(" ")[0].trim());
            List<KlineRecord> bars = eastmoneyProvider.fetchKlinesBySecid(
                    EastmoneyDataProvider.toSecid(symbol), BARS_LIMIT * 2, 101, 0);
            if (bars.size() > BARS_LIMIT) {
                bars = bars.subList(bars.size() - BARS_LIMIT, bars.size());
            }
            if (bars.isEmpty()) {
                return "❌ 无法获取 " + ticker + " 的筹码分布数据（" + tradeDate + "）。\n"
                        + "可能原因：数据源不可用、该日期非交易日或股票代码不正确。";
            }

            // 日期精确匹配优先；窗口内无该日期取最近一条
            int index = -1;
            for (int i = 0; i < bars.size(); i++) {
                if (bars.get(i).tradeDate().equals(target)) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                index = bars.size() - 1;
            }

            ChipCalculator.ChipMetrics m = ChipCalculator.compute(bars, index);
            String date = bars.get(index).tradeDate().toString();
            double profitPct = m.benefitPart() <= 1 ? m.benefitPart() * 100 : m.benefitPart();

            return "## 📊 筹码分布分析 - " + symbol + " (" + date + ")\n"
                    + "\n"
                    + "**数据来源**: eastmoney\n"
                    + "\n"
                    + "### 核心指标\n"
                    + String.format(LC, "- **获利比例**: %.1f%%（当前价格下持有浮盈的筹码占比）", profitPct) + "\n"
                    + String.format(LC, "- **平均成本**: %.2f 元", m.avgCost()) + "\n"
                    + "\n"
                    + "### 筹码集中度\n"
                    + "| 区间 | 成本下限 | 成本上限 | 集中度 |\n"
                    + "|------|---------|---------|------|\n"
                    + String.format(LC, "| 90%%筹码 | %.2f 元 | %.2f 元 | %.4f |",
                            m.cost90Low(), m.cost90High(), m.concentration90()) + "\n"
                    + String.format(LC, "| 70%%筹码 | %.2f 元 | %.2f 元 | %.4f |",
                            m.cost70Low(), m.cost70High(), m.concentration70()) + "\n"
                    + "\n"
                    + "### 筹码分析说明\n"
                    + "- 获利比例越高，说明持仓者整体盈利，抛压可能较大\n"
                    + "- 获利比例越低，说明大多数持仓者亏损，下方支撑较强\n"
                    + "- 筹码集中度越低（数值越小），说明筹码越集中，趋势可能越稳定\n"
                    + "- 90%筹码范围表示全市场90%的持仓者的成本区间\n";
        } catch (Exception e) {
            log.error("筹码分布分析失败", e);
            return "❌ 筹码分布分析失败: " + e.getMessage();
        }
    }
}
