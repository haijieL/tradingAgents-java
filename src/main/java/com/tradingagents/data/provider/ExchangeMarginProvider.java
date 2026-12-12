package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 沪深北三交易所融资融券汇总 Provider（两融工具的数据源，单位统一归一为元）
 *
 * 上交所 query.sse.com.cn queryMargin.do — 元, opDate/rzmre/rzche/rzye/rqylje/rzrqjyzl,
 *   需 Referer www.sse.com.cn; 无日期参数时返回最近若干交易日
 * 深交所 szse.cn ShowReport 1837_xxpl — 亿元(带千分位逗号), txtDate 按日查询,
 *   字段 jrrzmr/jrrzye/jrrjmc/jrrjyl/jrrjye/jrrzrjye
 * 北交所 bse.cn summaryInfoResult.do — 元, transDate 按日查询, JSONP 包装,
 *   需先访问披露页取 cookie（缺 cookie 时 302）, 字段 rzmre/rzye/rqyl/rqye/rzrqye
 */
@Slf4j
@Component
public class ExchangeMarginProvider {

    public static final String SSE = "上交所";
    public static final String SZSE = "深交所";
    public static final String BSE = "北交所";

    /** 单交易所单日两融汇总（元） */
    public record MarginRow(LocalDate opDate, String exchange,
                            double rzyeYuan, double rqyeYuan, double rzrqyeYuan) {
    }

    private static final DateTimeFormatter COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter DASHED = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String BSE_DISCLOSURE_PAGE = "https://www.bse.cn/disclosure/rzrq_trans_list.html";

    /** 北交所专用客户端（cookie 手动维护：JDK CookieManager 会把 C3VK 发成 RFC2965 v1 格式，服务端不认） */
    private final HttpClient bseClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /** BSE 会话 cookie（name→value，恒为 v0 线格式） */
    private final java.util.concurrent.ConcurrentHashMap<String, String> bseCookieJar =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 上交所无 cookie 依赖，复用无状态客户端 */
    private final HttpClient plainClient = HttpClient.newHttpClient();

    /** 上交所最近若干交易日的两融汇总 */
    public List<MarginRow> fetchSseRecent(int rows) {
        try {
            String url = "https://query.sse.com.cn/marketdata/tradedata/queryMargin.do"
                    + "?isPagination=true&pageHelp.cacheSize=1&pageHelp.beginPage=1"
                    + "&pageHelp.pageSize=" + rows + "&pageHelp.pageNo=1";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", UA)
                    .header("Referer", "https://www.sse.com.cn/")
                    .header("Accept", "*/*")
                    .GET().build();
            HttpResponse<String> response = plainClient
                    .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("SSE margin HTTP {}", response.statusCode());
                return List.of();
            }
            return parseSse(response.body(), SSE);
        } catch (Exception e) {
            log.warn("SSE margin fetch failed: {}", e.getMessage());
            return List.of();
        }
    }

    /** 深交所指定交易日两融汇总（亿元 → 元）；非交易日/无数据返回 null */
    public MarginRow fetchSzse(LocalDate date) {
        try {
            String url = "https://www.szse.cn/api/report/ShowReport/data"
                    + "?SHOWTYPE=JSON&CATALOGID=1837_xxpl&txtDate=" + date.format(DASHED)
                    + "&tab1PAGENO=1&random=0.7425245522795993";
            JsonNode root = JsonHttpClient.getJson(url);
            JsonNode dataArr = root.get(0).path("data");
            if (!dataArr.isArray() || dataArr.isEmpty()) {
                return null;
            }
            JsonNode row = dataArr.get(dataArr.size() - 1);
            double rzye = szseYiToYuan(row.path("jrrzye").asText(null));
            double rqye = szseYiToYuan(row.path("jrrjye").asText(null));
            double rzrqye = szseYiToYuan(row.path("jrrzrjye").asText(null));
            if (rzye == 0 && rzrqye == 0) {
                return null;
            }
            return new MarginRow(date, SZSE, rzye, rqye, rzrqye);
        } catch (Exception e) {
            log.warn("SZSE margin fetch failed for {}: {}", date, e.getMessage());
            return null;
        }
    }

    /** 北交所指定交易日两融汇总；非交易日/无数据返回 null */
    public MarginRow fetchBse(LocalDate date) {
        try {
            String body = bseGet("https://www.bse.cn/rzrqjyyexxController/summaryInfoResult.do"
                    + "?callback=cb&transDate=" + date.format(DASHED) + "&page=0");
            return parseBseRow(body, date);
        } catch (Exception e) {
            log.warn("BSE margin fetch failed for {}: {}", date, e.getMessage());
            return null;
        }
    }

    // ===== 解析（包可见供测试） =====

    static List<MarginRow> parseSse(String body, String exchange) {
        List<MarginRow> rows = new ArrayList<>();
        try {
            JsonNode list = JsonHttpClient.mapper().readTree(body).path("pageHelp").path("data");
            if (!list.isArray()) {
                return rows;
            }
            for (JsonNode row : list) {
                String opDate = row.path("opDate").asText(null);
                if (opDate == null || opDate.length() != 8) {
                    continue;
                }
                rows.add(new MarginRow(LocalDate.parse(opDate, COMPACT), exchange,
                        row.path("rzye").asDouble(0),
                        row.path("rqylje").asDouble(0),
                        row.path("rzrqjyzl").asDouble(0)));
            }
        } catch (Exception ignore) {
        }
        return rows;
    }

    static double szseYiToYuan(String text) {
        if (text == null) {
            return 0;
        }
        String cleaned = text.replace(",", "").trim();
        if (cleaned.isEmpty()) {
            return 0;
        }
        try {
            return Double.parseDouble(cleaned) * 1e8;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 载荷尾部 `, 'YYYY-MM-DD']` 是单引号非 JSON 片段，归一为双引号 */
    static String normalizeBseJsonp(String json) {
        return json == null ? null
                : json.replaceAll(",\\s*'([0-9]{4}-[0-9]{2}-[0-9]{2})'\\s*\\]$", ", \"$1\"]");
    }

    static MarginRow parseBseRow(String body, LocalDate date) {
        String json = normalizeBseJsonp(stripJsonp(body));
        if (json == null) {
            return null;
        }
        try {
            JsonNode outer = JsonHttpClient.mapper().readTree(json);
            JsonNode first = outer.get(0);
            if (first == null || !first.isArray() || first.isEmpty()) {
                return null;
            }
            JsonNode row = first.get(0);
            double rzye = row.path("rzye").asDouble(0);
            double rqye = row.path("rqye").asDouble(0);
            double rzrqye = row.path("rzrqye").asDouble(0);
            if (rzye == 0 && rzrqye == 0) {
                return null;
            }
            return new MarginRow(date, BSE, rzye, rqye, rzrqye);
        } catch (Exception e) {
            return null;
        }
    }

    /** 剥掉 JSONP 包装 `cb(...)` → 内部 JSON 文本 */
    static String stripJsonp(String body) {
        if (body == null) {
            return null;
        }
        int start = body.indexOf('(');
        int end = body.lastIndexOf(')');
        if (start < 0 || end <= start) {
            return null;
        }
        return body.substring(start + 1, end);
    }

    // ===== 北交所取数（恒生中间件握手：须先访问披露页取会话 cookie，API 调用须带显式 v0 Cookie 头） =====

    private String bseGet(String url) throws Exception {
        if (bseCookieJar.isEmpty()) {
            fetchBsePageForCookie();
        }
        HttpResponse<String> response = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            response = bseClient.send(bseRequest(url), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            captureBseCookies(response);
            if (response.statusCode() == 200 && looksLikeJsonp(response.body())) {
                return response.body();
            }
            // 302：cookie 失效/被消费，重走披露页握手后带新 cookie 重试
            fetchBsePageForCookie();
        }
        return response == null ? "" : response.body();
    }

    /** 访问披露页完成会话握手（首个请求 302+Set-Cookie，cookie 存 jar 即视为握手完成） */
    private synchronized void fetchBsePageForCookie() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BSE_DISCLOSURE_PAGE))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", UA)
                .GET().build();
        HttpResponse<String> response = bseClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        captureBseCookies(response);
    }

    private HttpRequest bseRequest(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", UA)
                .header("Referer", BSE_DISCLOSURE_PAGE)
                .header("Accept", "*/*");
        if (!bseCookieJar.isEmpty()) {
            builder.header("Cookie", bseCookieJar.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(java.util.stream.Collectors.joining("; ")));
        }
        return builder.GET().build();
    }

    private void captureBseCookies(HttpResponse<String> response) {
        response.headers().allValues("set-cookie").forEach(header ->
                java.net.HttpCookie.parse(header).forEach(cookie -> {
                    if (cookie.getValue() != null && !cookie.getValue().isBlank()) {
                        bseCookieJar.put(cookie.getName(), cookie.getValue());
                    }
                }));
    }

    private static boolean looksLikeJsonp(String body) {
        String json = stripJsonp(body);
        return json != null && json.strip().startsWith("[");
    }
}
