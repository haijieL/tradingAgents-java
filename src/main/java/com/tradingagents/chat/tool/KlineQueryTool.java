package com.tradingagents.chat.tool;

import com.tradingagents.data.service.MarketDataService;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.ToolCatalog;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
@ToolCatalog(category = "market", dataSource = DataSourceHandling.PARTIAL)
public class KlineQueryTool {

    private final MarketDataService marketDataService;

    public KlineQueryTool(MarketDataService marketDataService) {
        this.marketDataService = marketDataService;
    }

    @Tool(description = "查询股票的K线数据摘要，包含近期价格走势、均线和技术指标。period可选: daily, weekly, monthly")
    public String queryKline(@ToolParam(description = "股票代码，如 600519") String stockCode,
                             @ToolParam(description = "周期: daily/weekly/monthly") String period) {
        if (period == null || period.isBlank()) period = "daily";
        String context = marketDataService.buildMultiTimeframeContext(stockCode, 60);
        if (context == null || context.isBlank()) {
            return "未找到 " + stockCode + " 的K线数据";
        }
        // Truncate to avoid token overflow
        if (context.length() > 3000) {
            context = context.substring(0, 3000) + "\n...(数据已截断)";
        }
        return context;
    }

    @Tool(description = "查询股票的技术指标摘要，包含MA、MACD、RSI、KDJ等指标")
    public String queryIndicators(@ToolParam(description = "股票代码") String stockCode) {
        String indicators = marketDataService.buildIndicatorSummary(stockCode, 60);
        if (indicators == null || indicators.isBlank()) {
            return "未找到 " + stockCode + " 的技术指标数据";
        }
        return indicators;
    }
}
