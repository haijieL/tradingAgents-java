package com.tradingagents.tools.social;

import com.tradingagents.data.provider.EastmoneyNewsProvider;
import com.tradingagents.data.repository.StockInfoRepository;
import com.tradingagents.tools.news.ChinaNewsTool;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * A股个股情绪工具：新闻标题词表打分（偏多/偏空/中性）
 * （最近 10 条标题，正/负词计数比较 → 偏多/偏空/中性）。
 * 社媒数据源接入前，新闻标题打分即当前主路径。
 */
@Component
@ToolCatalog(category = "social", dataSource = DataSourceHandling.SELF_CONTAINED)
public class ChinaSentimentTool {

    private static final Logger log = LoggerFactory.getLogger(ChinaSentimentTool.class);

    /** 情绪词表 */
    private static final List<String> POS_WORDS = List.of(
            "上涨", "利好", "增长", "突破", "买入", "增持", "大涨", "新高", "预增");
    private static final List<String> NEG_WORDS = List.of(
            "下跌", "利空", "减少", "跌破", "卖出", "减持", "大跌", "新低", "亏损");

    private final EastmoneyNewsProvider newsProvider;
    private final StockInfoRepository stockRepo;

    public ChinaSentimentTool(EastmoneyNewsProvider newsProvider, StockInfoRepository stockRepo) {
        this.newsProvider = newsProvider;
        this.stockRepo = stockRepo;
    }

    @Tool(description = "分析A股个股新闻情绪：基于最近新闻标题的正/负关键词打分，给出偏多/偏空/中性评级")
    public String getStockSentimentUnified(
            @ToolParam(description = "股票代码（A股6位数字，如 600519）") String ticker,
            @ToolParam(description = "当前日期，格式 YYYY-MM-DD") String currDate) {

        log.info("[统一情绪工具] 分析股票: {}", ticker);
        try {
            String cleanTicker = ticker == null ? "" : ticker
                    .replace(".SH", "").replace(".SZ", "").replace(".SS", "")
                    .replace(".HK", "").replace(".XSHE", "").replace(".XSHG", "");
            String companyName = stockRepo.findById(cleanTicker)
                    .map(info -> info.getName())
                    .filter(name -> name != null && !name.isBlank())
                    .orElse(cleanTicker);

            String resultSection = analyzeNewsSentiment(cleanTicker, companyName);

            return "# " + ticker + " 情绪分析\n\n"
                    + "**股票类型**: 中国A股\n"
                    + "**分析日期**: " + currDate + "\n\n"
                    + resultSection + "\n\n"
                    + "---\n"
                    + "*数据来源: 根据股票类型自动选择最适合的情绪数据源*\n";
        } catch (Exception e) {
            log.error("[统一情绪工具] 执行失败", e);
            return "统一情绪分析工具执行失败: " + e.getMessage();
        }
    }

    /** 新闻标题打分：词表计数比较 → 评级与输出模板 */
    String analyzeNewsSentiment(String cleanTicker, String companyName) {
        String keyword = (companyName != null && !companyName.isBlank()) ? companyName : cleanTicker;
        List<EastmoneyNewsProvider.NewsArticle> articles = newsProvider.searchArticles(keyword, 20);
        if (articles.isEmpty()) {
            return "## 中文市场情绪\n暂无相关数据（建议上传社媒数据）";
        }

        List<String> recentTitles = articles.stream()
                .limit(10)
                .map(EastmoneyNewsProvider.NewsArticle::title)
                .toList();

        int posCount = 0;
        int negCount = 0;
        for (String title : recentTitles) {
            if (title == null || title.isBlank()) {
                continue;
            }
            for (String w : POS_WORDS) {
                if (title.contains(w)) {
                    posCount++;
                }
            }
            for (String w : NEG_WORDS) {
                if (title.contains(w)) {
                    negCount++;
                }
            }
        }

        String sentimentScore = "中性";
        if (posCount > negCount) {
            sentimentScore = "偏多";
        }
        if (negCount > posCount) {
            sentimentScore = "偏空";
        }

        StringBuilder summaryLines = new StringBuilder();
        for (int i = 0; i < Math.min(5, recentTitles.size()); i++) {
            summaryLines.append("- ").append(recentTitles.get(i)).append('\n');
        }

        return "## 新闻情绪分析（备用数据源）\n"
                + "**股票**: " + cleanTicker + "\n"
                + "**情绪评级**: " + sentimentScore + " (正向词:" + posCount + ", 负向词:" + negCount + ")\n\n"
                + "### 最近新闻摘要\n"
                + summaryLines
                + "\n*基于最近 " + recentTitles.size() + " 条新闻标题分析*\n";
    }
}
