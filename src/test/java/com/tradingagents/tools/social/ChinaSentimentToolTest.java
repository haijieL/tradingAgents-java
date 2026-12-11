package com.tradingagents.tools.social;

import com.tradingagents.data.provider.EastmoneyNewsProvider;
import com.tradingagents.data.entity.StockInfo;
import com.tradingagents.data.repository.StockInfoRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class ChinaSentimentToolTest {

    private EastmoneyNewsProvider providerWith(List<EastmoneyNewsProvider.NewsArticle> articles) {
        EastmoneyNewsProvider provider = Mockito.mock(EastmoneyNewsProvider.class);
        when(provider.searchArticles(anyString(), anyInt())).thenReturn(articles);
        return provider;
    }

    private static EastmoneyNewsProvider.NewsArticle article(String title) {
        return new EastmoneyNewsProvider.NewsArticle(title, "", "2026-12-10 10:00:00", "");
    }

    private static StockInfo stock(String name) {
        StockInfo info = new StockInfo();
        info.setCode("600519");
        info.setName(name);
        return info;
    }

    @Test
    void positiveTitlesYieldBullish() {
        List<EastmoneyNewsProvider.NewsArticle> articles = List.of(
                article("贵州茅台股价大涨创新高"),
                article("茅台业绩预增利好频出"),
                article("某公司股价大跌"));
        StockInfoRepository repo = Mockito.mock(StockInfoRepository.class);
        when(repo.findById("600519")).thenReturn(Optional.of(stock("贵州茅台")));
        ChinaSentimentTool tool = new ChinaSentimentTool(providerWith(articles), repo);

        String out = tool.analyzeNewsSentiment("600519", "贵州茅台");
        assertThat(out)
                .contains("## 新闻情绪分析（备用数据源）")
                .contains("**股票**: 600519")
                // 大涨+新高=2，预增+利好=2，大跌=1 → (4,1)
                .contains("**情绪评级**: 偏多 (正向词:4, 负向词:1)")
                .contains("### 最近新闻摘要")
                .contains("- 贵州茅台股价大涨创新高")
                .contains("*基于最近 3 条新闻标题分析*");
    }

    @Test
    void negativeTitlesYieldBearish() {
        List<EastmoneyNewsProvider.NewsArticle> articles = List.of(
                article("股价跌破关键位"),
                article("业绩亏损利空落地"),
                article("减持公告后股价下跌"));
        ChinaSentimentTool tool = new ChinaSentimentTool(providerWith(articles), Mockito.mock(StockInfoRepository.class));

        String out = tool.analyzeNewsSentiment("000001", "平安银行");
        assertThat(out).contains("**情绪评级**: 偏空");
    }

    @Test
    void balancedTitlesYieldNeutral() {
        List<EastmoneyNewsProvider.NewsArticle> articles = List.of(
                article("利好政策出台"),
                article("利空消息消化"));
        ChinaSentimentTool tool = new ChinaSentimentTool(providerWith(articles), Mockito.mock(StockInfoRepository.class));

        String out = tool.analyzeNewsSentiment("600519", "贵州茅台");
        assertThat(out).contains("**情绪评级**: 中性 (正向词:1, 负向词:1)");
    }

    @Test
    void noNewsFallsBackToCnPlaceholder() {
        ChinaSentimentTool tool = new ChinaSentimentTool(providerWith(List.of()), Mockito.mock(StockInfoRepository.class));

        String out = tool.analyzeNewsSentiment("600519", "贵州茅台");
        assertThat(out).isEqualTo("## 中文市场情绪\n暂无相关数据（建议上传社媒数据）");
    }

    @Test
    void onlyTenTitlesAnalyzedButFiveListed() {
        List<EastmoneyNewsProvider.NewsArticle> articles = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            articles.add(article("公司发布新品公告" + i));
        }
        ChinaSentimentTool tool = new ChinaSentimentTool(providerWith(articles), Mockito.mock(StockInfoRepository.class));

        String out = tool.analyzeNewsSentiment("600519", "贵州茅台");
        assertThat(out).contains("*基于最近 10 条新闻标题分析*");
        // 「公告」不在情绪词表 → 全部中性；摘要只列 5 条
        assertThat(out).contains("**情绪评级**: 中性");
        assertThat(out.lines().filter(line -> line.startsWith("- ")).count()).isEqualTo(5);
    }
}
