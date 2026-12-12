package com.tradingagents.tools.news;

import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.data.provider.EastmoneyNewsProvider;
import com.tradingagents.data.repository.StockInfoRepository;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A股个股新闻工具：公司别名 → 公司直指度评分 0-100 → 排序取前 20 → 高置信 85 阈值。
 * 数据源：东财个股新闻（实时）→ 财联社快讯关键词过滤降级。
 */
@Component
@ToolCatalog(category = "news", dataSource = DataSourceHandling.SELF_CONTAINED, timeout = TimeoutTier.NORMAL)
public class ChinaNewsTool {

    private static final Logger log = LoggerFactory.getLogger(ChinaNewsTool.class);
    private static final int NEWS_LOOKBACK_DAYS = 7;
    private static final int NEWS_LIMIT = 20;
    private static final int HIGH_CONFIDENCE_SCORE = 85;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter TIME_DISPLAY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final List<String> DIRECT_EVENT_KEYWORDS = List.of(
            "业绩", "财报", "公告", "年报", "季报", "半年报", "业绩预告", "业绩快报", "回购", "分红",
            "派息", "增持", "减持", "合作", "协议", "中标", "签约", "发布", "发货", "落地",
            "停牌", "复牌", "重组", "并购", "回应", "传闻", "辟谣", "澄清");
    private static final List<String> BROAD_CONTEXT_KEYWORDS = List.of(
            "资本市场", "市场大事提醒", "大事提醒", "国家统计局", "重磅数据", "板块", "指数", "etf",
            "基金", "资金流入", "资金流出", "市场", "a股", "沪深", "早报", "午报", "晚报",
            "策略", "一周", "下周");
    private static final List<String> ENUMERATION_MARKERS = List.of("等", "多家", "多只", "多股", "名单", "提醒");
    private static final Set<String> GENERIC_ALIAS_TERMS = Set.of(
            "银行", "证券", "保险", "科技", "医药", "药业", "电子", "集团", "股份", "控股",
            "发展", "实业", "能源", "电力", "信息", "投资", "材料", "航空", "汽车", "家居",
            "制造", "通信", "地产");
    private static final List<String> NAME_SUFFIXES = List.of(
            "股份有限公司", "集团股份有限公司", "集团有限公司", "有限公司", "股份", "集团");

    private final EastmoneyNewsProvider newsProvider;
    private final ClsTelegraphProvider clsProvider;
    private final StockInfoRepository stockRepo;

    public ChinaNewsTool(EastmoneyNewsProvider newsProvider,
                         ClsTelegraphProvider clsProvider,
                         StockInfoRepository stockRepo) {
        this.newsProvider = newsProvider;
        this.clsProvider = clsProvider;
        this.stockRepo = stockRepo;
    }

    @Tool(description = "获取A股个股新闻，按公司直指度与事件相关性排序（回看一周，最多20条）。"
            + "优先东财个股新闻，无命中时降级财联社快讯关键词过滤")
    public String getStockNewsUnified(
            @ToolParam(description = "股票代码（A股6位数字，如 600519）") String ticker,
            @ToolParam(description = "当前日期，格式 YYYY-MM-DD") String currDate) {

        log.info("[统一新闻工具] 分析股票: {}", ticker);
        try {
            String symbol = normalizeAShareSymbol(ticker);
            String currDateClean = currDate == null ? "" : currDate.split(" ")[0].trim();
            LocalDate analysisDate = LocalDate.parse(currDateClean);
            LocalDate startDate = analysisDate.minusDays(NEWS_LOOKBACK_DAYS - 1);

            String companyName = companyNameOf(symbol);
            List<NewsItem> news = fetchRankedNews(symbol, companyName, analysisDate);

            List<String> resultData = new ArrayList<>();
            if (!news.isEmpty()) {
                resultData.add(formatNewsSection(news, "东方财富新闻（实时）",
                        "已按分析日期窗口严格过滤，并按公司直指度与事件相关性择优排序展示"));
            } else {
                resultData.add("## A股新闻\n未获取到符合分析日期窗口的新闻数据。");
            }

            return "# " + ticker + " 新闻分析\n\n"
                    + "**股票类型**: 中国A股\n"
                    + "**分析日期**: " + currDateClean + "\n"
                    + "**新闻时间范围**: " + startDate.format(DATE) + " 至 " + analysisDate.format(DATE) + "\n\n"
                    + String.join("\n", resultData) + "\n\n"
                    + "---\n"
                    + "*A股优先路径: 东方财富新闻（实时） → 财联社快讯（关键词过滤）*\n"
                    + "*当前分析优先级: eastmoney > cls*\n";
        } catch (Exception e) {
            log.error("[统一新闻工具] 执行失败", e);
            return "统一新闻工具执行失败: " + e.getMessage();
        }
    }

    private String companyNameOf(String symbol) {
        return stockRepo.findById(symbol)
                .map(info -> collapse(info.getName()))
                .filter(name -> !name.isBlank() && !isPlaceholder(name, symbol))
                .orElse(null);
    }

    // ===== 实时取数与排序 =====

    private List<NewsItem> fetchRankedNews(String symbol, String companyName, LocalDate analysisDate) {
        LocalDateTime windowStart = analysisDate.minusDays(NEWS_LOOKBACK_DAYS - 1).atStartOfDay();
        LocalDateTime windowEnd = analysisDate.atTime(23, 59, 59);

        List<NewsItem> candidates = new ArrayList<>();
        String keyword = (companyName != null && !companyName.isBlank()) ? companyName : symbol;
        for (EastmoneyNewsProvider.NewsArticle article : newsProvider.searchArticles(keyword, 40)) {
            LocalDateTime publishTime = parseTime(article.date());
            if (publishTime == null || publishTime.isBefore(windowStart) || publishTime.isAfter(windowEnd)) {
                continue;
            }
            candidates.add(new NewsItem(article.title(), "", article.content(),
                    publishTime, "东方财富", article.url(), "", ""));
        }

        List<NewsItem> ranked = rankNews(candidates, symbol, companyName, NEWS_LIMIT);
        if (!ranked.isEmpty()) {
            return ranked;
        }

        // 降级：财联社 24 小时快讯按公司名/别名/代码过滤（别名集与相关性评分同源，精度由评分把关）
        try {
            Set<String> matchTerms = new LinkedHashSet<>();
            if (companyName != null && !companyName.isBlank()) {
                matchTerms.add(companyName);
                matchTerms.addAll(companyAliases(companyName));
            }
            matchTerms.add(symbol);
            for (ClsTelegraphProvider.TelegraphItem telegraph : clsProvider.fetchTelegraphsLast24h()) {
                String content = collapse(telegraph.content());
                if (matchTerms.stream().anyMatch(content::contains)) {
                    candidates.add(new NewsItem(abbreviate(content, 60), "", content,
                            LocalDateTime.now(), "财联社", "", "", ""));
                }
            }
            ranked = rankNews(candidates, symbol, companyName, NEWS_LIMIT);
        } catch (Exception e) {
            log.warn("[统一新闻工具] 财联社降级链失败: {}", e.getMessage());
        }
        return ranked;
    }

    // ===== 相关性评分 =====

    record NewsItem(String title, String summary, String content, LocalDateTime publishTime,
                    String source, String url, String category, String importance) {
    }

    static List<NewsItem> rankNews(List<NewsItem> newsList, String symbol, String companyName, int limit) {
        List<String> aliases = companyAliases(companyName);
        record Scored(NewsItem item, int score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (NewsItem news : newsList) {
            int score = relevanceScore(news, symbol, companyName, aliases);
            if (score <= 0) {
                continue;
            }
            scored.add(new Scored(news, score));
        }
        scored.sort(Comparator
                .comparingInt(Scored::score).reversed()
                .thenComparing(s -> s.item().publishTime() == null
                        ? LocalDateTime.MIN : s.item().publishTime(),
                        Comparator.reverseOrder()));
        return scored.stream()
                .limit(limit)
                .map(Scored::item)
                .toList();
    }

    static int relevanceScore(NewsItem news, String symbol, String companyName, List<String> aliases) {
        String title = collapse(news.title());
        String bodyText = joinNonBlank(" ", collapse(news.summary()), collapse(news.content()));
        String bodyForScoring = stripRedundantTitle(title, bodyText);
        String symbolClean = symbol.length() >= 6 ? symbol : String.format(Locale.ROOT, "%6s", symbol).replace(' ', '0');

        List<String> titleAliasMatches = findMatchingAliases(title, aliases);
        List<String> bodyAliasMatches = findMatchingAliases(bodyForScoring, aliases);
        boolean titleHasSymbol = title.contains(symbolClean) || title.contains(symbol);
        boolean bodyHasSymbol = bodyForScoring.contains(symbolClean) || bodyForScoring.contains(symbol);
        boolean titleHasCompanyName = textContainsCompanyName(title, companyName);
        boolean bodyHasCompanyName = textContainsCompanyName(bodyForScoring, companyName);

        int score = 0;

        if (titleHasSymbol) {
            score += 90;
        } else if (bodyHasSymbol) {
            score += 35;
        }

        if (titleHasCompanyName) {
            score += 70;
        } else if (!titleAliasMatches.isEmpty()) {
            score += 55;
        }

        if (!titleAliasMatches.isEmpty() && startsWithAnyAlias(title, titleAliasMatches)) {
            score += 15;
        }

        if (bodyHasCompanyName) {
            score += 30;
        } else if (!bodyAliasMatches.isEmpty()) {
            score += 20;
        }

        if (containsAny(title, DIRECT_EVENT_KEYWORDS)) {
            score += 18;
        } else if (containsAny(bodyForScoring, DIRECT_EVENT_KEYWORDS)) {
            score += 8;
        }

        String category = collapse(news.category());
        String importance = collapse(news.importance());
        if (category.equals("company_announcement")) {
            score += 15;
        }
        if (importance.equals("high")) {
            score += 12;
        } else if (importance.equals("medium")) {
            score += 6;
        }

        if (containsAny(title, BROAD_CONTEXT_KEYWORDS)) {
            score -= 35;
        }

        if (!titleAliasMatches.isEmpty() && containsAny(title, ENUMERATION_MARKERS)) {
            score -= 20;
        }

        if (titleAliasMatches.isEmpty() && !titleHasSymbol && !titleHasCompanyName
                && (!bodyAliasMatches.isEmpty() || bodyHasSymbol || bodyHasCompanyName)) {
            score -= 25;
        }

        if (titleAliasMatches.isEmpty() && bodyAliasMatches.isEmpty() && !titleHasSymbol && !bodyHasSymbol) {
            score -= 25;
        }

        return Math.max(0, Math.min(100, score));
    }

    static boolean isHighConfidence(NewsItem news, String symbol, String companyName) {
        List<String> aliases = companyAliases(companyName);
        int score = relevanceScore(news, symbol, companyName, aliases);
        if (score < HIGH_CONFIDENCE_SCORE) {
            return false;
        }
        String title = collapse(news.title());
        if (title.isEmpty()) {
            return false;
        }
        List<String> titleAliasMatches = findMatchingAliases(title, aliases);
        String symbolClean = symbol.length() >= 6 ? symbol : String.format(Locale.ROOT, "%6s", symbol).replace(' ', '0');
        boolean titleHasSymbol = title.contains(symbolClean) || title.contains(symbol);
        boolean startsWithAlias = !titleAliasMatches.isEmpty() && startsWithAnyAlias(title, titleAliasMatches);

        if (containsAny(title, BROAD_CONTEXT_KEYWORDS) || containsAny(title, ENUMERATION_MARKERS)) {
            return false;
        }
        if (!(titleHasSymbol || textContainsCompanyName(title, companyName) || startsWithAlias)) {
            return false;
        }
        return containsAny(title, DIRECT_EVENT_KEYWORDS) || collapse(news.category()).equals("company_announcement");
    }

    // ===== 别名构造 =====

    static List<String> companyAliases(String companyName) {
        if (companyName == null || companyName.isBlank()) {
            return List.of();
        }
        String normalized = collapse(companyName);
        Set<String> aliases = new LinkedHashSet<>();
        addAlias(aliases, normalized);

        for (String suffix : NAME_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
                addAlias(aliases, normalized.substring(0, normalized.length() - suffix.length()));
            }
        }

        if (normalized.length() >= 4) {
            String shortened = normalized.substring(2);
            if (!shortened.isBlank() && !GENERIC_ALIAS_TERMS.contains(shortened)) {
                addAlias(aliases, shortened);
            }
        }

        for (String alias : new ArrayList<>(aliases)) {
            String nfkc = nfkc(alias);
            if (nfkc.length() >= 3 && "ABH".indexOf(Character.toUpperCase(nfkc.charAt(nfkc.length() - 1))) >= 0) {
                String stripped = nfkc.substring(0, nfkc.length() - 1).trim();
                if (!stripped.isBlank() && !GENERIC_ALIAS_TERMS.contains(stripped)) {
                    addAlias(aliases, stripped);
                }
            }
        }

        return aliases.stream()
                .filter(a -> a.length() >= 2)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
    }

    private static void addAlias(Set<String> aliases, String value) {
        String text = collapse(value);
        if (text.isBlank() || text.length() < 2) {
            return;
        }
        aliases.add(text);
        String nfkc = nfkc(text);
        if (!nfkc.isBlank() && !nfkc.equals(text) && nfkc.length() >= 2) {
            aliases.add(nfkc);
        }
    }

    // ===== 文本工具 =====

    static String collapse(String value) {
        return value == null ? "" : String.join(" ", value.split("\\s+")).trim();
    }

    static String nfkc(String text) {
        String collapsed = collapse(text);
        return collapsed.isEmpty() ? "" : Normalizer.normalize(collapsed, Normalizer.Form.NFKC);
    }

    static boolean textContainsCompanyName(String text, String companyName) {
        String t = collapse(text);
        String n = collapse(companyName);
        if (t.isEmpty() || n.isEmpty()) {
            return false;
        }
        if (t.contains(n)) {
            return true;
        }
        return nfkc(n).isEmpty() ? false : nfkc(t).contains(nfkc(n));
    }

    static List<String> findMatchingAliases(String text, List<String> aliases) {
        String t = collapse(text);
        List<String> matches = new ArrayList<>();
        if (t.isEmpty() || aliases.isEmpty()) {
            return matches;
        }
        String tNfkc = nfkc(t);
        for (String alias : aliases) {
            String a = collapse(alias);
            if (a.isEmpty()) {
                continue;
            }
            String aNfkc = nfkc(a);
            if (t.contains(a) || (!aNfkc.isEmpty() && tNfkc.contains(aNfkc))) {
                matches.add(a);
            }
        }
        return matches;
    }

    static boolean startsWithAnyAlias(String text, List<String> aliases) {
        String t = collapse(text);
        if (t.isEmpty() || aliases.isEmpty()) {
            return false;
        }
        String tNfkc = nfkc(t);
        for (String alias : aliases) {
            String a = collapse(alias);
            if (a.isEmpty()) {
                continue;
            }
            String aNfkc = nfkc(a);
            if (t.startsWith(a) || (!aNfkc.isEmpty() && tNfkc.startsWith(aNfkc))) {
                return true;
            }
        }
        return false;
    }

    /** 正文以标题开头时剥除 */
    static String stripRedundantTitle(String title, String bodyText) {
        if (title == null || title.isBlank() || bodyText == null || bodyText.isBlank()) {
            return bodyText == null ? "" : bodyText;
        }
        return bodyText.startsWith(title) ? bodyText.substring(title.length()).trim() : bodyText;
    }

    static boolean containsAny(String text, List<String> keywords) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static String joinNonBlank(String sep, String a, String b) {
        if (a == null || a.isBlank()) return b == null ? "" : b;
        if (b == null || b.isBlank()) return a;
        return a + sep + b;
    }

    // ===== 输出格式 =====

    static String formatNewsSection(List<NewsItem> newsList, String sectionTitle, String sourceNote) {
        if (newsList == null || newsList.isEmpty()) {
            return "";
        }
        StringBuilder header = new StringBuilder("## " + sectionTitle);
        if (sourceNote != null && !sourceNote.isBlank()) {
            header.append("\n**说明**: ").append(sourceNote);
        }
        StringBuilder out = new StringBuilder(header.toString());
        for (NewsItem news : newsList) {
            out.append('\n').append(formatNewsItem(news));
        }
        return out.toString();
    }

    static String formatNewsItem(NewsItem news) {
        String title = collapse(news.title());
        if (title.isBlank()) {
            title = "无标题";
        }
        StringBuilder first = news.url() == null || news.url().isBlank()
                ? new StringBuilder("- **" + title + "**")
                : new StringBuilder("- [**" + title + "**](" + news.url() + ")");

        String summary = collapse(news.summary());
        if (summary.isBlank()) {
            String content = collapse(news.content());
            if (!content.isBlank()) {
                summary = content.length() <= 160 ? content : content.substring(0, 160) + "...";
            }
        }

        String time = news.publishTime() != null ? news.publishTime().format(TIME_DISPLAY) : "未知时间";
        StringBuilder out = new StringBuilder(first.toString());
        out.append("\n  - 时间: ").append(time).append(" | 来源: ")
                .append(news.source() == null || news.source().isBlank() ? "未知来源" : news.source());
        if (!summary.isBlank()) {
            out.append("\n  - 摘要: ").append(summary);
        }
        out.append("\n  - 类别: 其他 | 情绪: 中性 | 重要性: 中");
        return out.toString();
    }

    // ===== 代码与工具 =====

    static String normalizeAShareSymbol(String ticker) {
        return ticker == null ? "" : ticker.toUpperCase(Locale.ROOT)
                .replace(".SH", "").replace(".SZ", "").replace(".SS", "")
                .replace(".XSHE", "").replace(".XSHG", "");
    }

    private static boolean isPlaceholder(String name, String symbol) {
        return name.equals(symbol) || name.equals("股票" + symbol);
    }

    private static LocalDateTime parseTime(String date) {
        if (date == null || date.isBlank()) {
            return null;
        }
        String text = date.trim();
        if (text.length() > 19) {
            text = text.substring(0, 19);
        }
        try {
            return LocalDateTime.parse(text.replace("T", " "),
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            try {
                return LocalDate.parse(text, DATE).atStartOfDay();
            } catch (Exception e2) {
                return null;
            }
        }
    }

    private static String abbreviate(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "...";
    }
}
