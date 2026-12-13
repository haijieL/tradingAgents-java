package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 东方财富新闻 Provider (个股新闻 + 行业新闻)
 *
 * 接口: search-api-web.eastmoney.com/search/jsonp (资讯全文搜索)
 * 返回 jsonp 格式，剥离回调函数名后解析
 *
 * 调用点: ChinaNewsTool（个股新闻相关性排序）/ NewsQueryTool（关键词搜索）
 */
@Slf4j
@Component
public class EastmoneyNewsProvider {

    private static final String SEARCH_URL =
            "https://search-api-web.eastmoney.com/search/jsonp?cb=cb&param=%s";

    /**
     * 结构化个股新闻搜索（供新闻工具做相关性排序）：东财全文搜索，剥 <em> 高亮标签。
     */
    public record NewsArticle(String title, String content, String date, String url) {
    }

    public List<NewsArticle> searchArticles(String keyword, int pageSize) {
        try {
            JsonNode articles = searchNews(keyword, pageSize);
            if (articles == null || articles.isEmpty()) {
                return List.of();
            }
            List<NewsArticle> out = new ArrayList<>();
            for (JsonNode article : articles) {
                out.add(new NewsArticle(
                        cleanHighlight(article.path("title").asText("")),
                        cleanHighlight(article.path("content").asText("")),
                        article.path("date").asText(""),
                        article.path("url").asText("")));
            }
            return out;
        } catch (Exception e) {
            log.warn("searchArticles failed for {}: {}", keyword, e.getMessage());
            return List.of();
        }
    }

    private static String cleanHighlight(String text) {
        return text == null ? "" : text.replace("<em>", "").replace("</em>", "");
    }

    /**
     * 调用东财全文搜索接口，返回新闻数组 (可能为 null)
     */
    private JsonNode searchNews(String keyword, int pageSize) throws Exception {
        // param 为一个内嵌 JSON，需要 URL 编码
        String param = """
                {"uid":"","keyword":"%s","type":["cmsArticleWebOld"],"client":"web","clientType":"web","clientVersion":"curr","param":{"cmsArticleWebOld":{"searchScope":"default","sort":"time","pageIndex":1,"pageSize":%d,"preTag":"","postTag":""}}}
                """.formatted(URLEncoder.encode(keyword, StandardCharsets.UTF_8).replace("+", "%20"), pageSize)
                .strip();
        String url = String.format(SEARCH_URL, URLEncoder.encode(param, StandardCharsets.UTF_8));
        String body = JsonHttpClient.getString(url);
        // jsonp: cb({...}) → {...}
        if (body.startsWith("cb(")) {
            body = body.substring(3, body.length() - 1);
        }
        JsonNode root = JsonHttpClient.mapper().readTree(body);
        return root.path("result").path("cmsArticleWebOld");
    }

    private static LocalDateTime parseDate(String date) {
        if (date == null || date.isBlank()) return null;
        try {
            if (date.length() > 19) date = date.substring(0, 19);
            return LocalDateTime.parse(date.replace("T", " "),
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            return null;
        }
    }
}
