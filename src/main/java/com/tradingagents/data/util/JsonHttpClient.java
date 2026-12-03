package com.tradingagents.data.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingagents.api.AnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 轻量 JSON HTTP 客户端 (JDK HttpClient + Jackson)
 * data 层各 Provider 共用
 */
public final class JsonHttpClient {

    private static final Logger log = LoggerFactory.getLogger(JsonHttpClient.class);

    /** 完整 Chrome UA（与 WebClientConfig 一致），避免东财风控命中半吊子 Java UA 特征 */
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    /** push2/push2his 是 quote.eastmoney.com 网页前端的内部接口，正常浏览器流量均携带该 Referer */
    private static final String EASTMONEY_REFERER = "https://quote.eastmoney.com/";

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonHttpClient() {}

    /** GET 请求，返回原始 body 文本；失败抛异常，由调用方决定容错策略 */
    public static String getString(String url) throws Exception {
        return send(baseRequest(url).GET().build());
    }

    /** GET 请求并解析为 JsonNode */
    public static JsonNode getJson(String url) throws Exception {
        return MAPPER.readTree(getString(url));
    }

    /** POST 请求，body 为 Map/POJO (Jackson 序列化为 JSON 发送)，响应解析为 JsonNode；失败抛异常，由调用方决定容错策略 */
    public static JsonNode postJson(String url, Object body) throws Exception {
        HttpRequest request = baseRequest(url)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        return MAPPER.readTree(send(request));
    }

    /** 统一浏览器化请求头；仅东财域名补 Referer（本客户端同时服务腾讯/财联社，交叉 Referer 反而异常） */
    private static HttpRequest.Builder baseRequest(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "zh-CN,zh;q=0.9");
        String host = URI.create(url).getHost();
        if (host != null && (host.equals("eastmoney.com") || host.endsWith(".eastmoney.com"))) {
            builder.header("Referer", EASTMONEY_REFERER);
        }
        return builder;
    }

    /** URL query 参数编码 */
    public static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    private static String send(HttpRequest request) {
        HttpResponse<String> response = null;
        try {
            response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.error("JsonHttpClient IOException error:", e);
            throw new RuntimeException(e);
        } catch (InterruptedException e) {
            log.error("JsonHttpClient InterruptedException error:", e);
            throw new RuntimeException(e);
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " from " + request.uri());
        }
        return response.body();
    }
}
