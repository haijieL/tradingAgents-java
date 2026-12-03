package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * 财联社快讯 Provider
 *
 * 接口: cls.cn/v1/roll/get_roll_list (GET)
 * 旧 nodeapi/updateTelegraphList 已随财联社前端改版下线 (2026-12 实测 404)；
 * refresh_type=1 + last_time 表示取该时间之前的快讯，向回翻页补足条数；
 * 单次 rn 上限 50 (实测 rn=100 返回空列表)；sv 需跟随站点前端版本
 * 签名规则(公开已知): 参数按 key 排序拼接 → sha1 → md5 → sign
 *
 * 调用点:
 *  - MarketSentimentController.getClsTelegraph: clsProvider.fetchTelegraphs(count)
 *  - NewsQueryTool / ClsTelegraphTool: item.content() / item.level() / item.time()
 *  - AnalysisService: clsProvider.buildMacroNewsContext()
 */
@Slf4j
@Component
public class ClsTelegraphProvider {

    private static final String TELEGRAPH_URL = "https://www.cls.cn/v1/roll/get_roll_list";
    private static final String SV = "8.7.9";
    /** 服务端单次条数上限，rn 超过实测返回空列表 */
    private static final int MAX_RN_PER_REQUEST = 50;
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * 快讯条目 (record，字段名与调用点保持一致)
     * ClsTelegraphTool:  item.level() / item.time() / item.content()
     */
    public record TelegraphItem(String time, String level, String content) {}

    /**
     * 拉取最近 count 条快讯 (时间倒序)；单次服务端上限 50 条，超出按 last_time 向回翻页补齐
     */
    public List<TelegraphItem> fetchTelegraphs(int count) {
        List<TelegraphItem> items = new ArrayList<>();
        if (count <= 0) {
            return items;
        }
        try {
            long lastTime = Instant.now().getEpochSecond();
            while (items.size() < count) {
                int rn = Math.min(count - items.size(), MAX_RN_PER_REQUEST);
                JsonNode root = JsonHttpClient.getJson(signedUrl(lastTime, rn));
                JsonNode rollData = root.path("data").path("roll_data");
                if (!rollData.isArray() || rollData.size() == 0) {
                    break;
                }
                long oldest = lastTime;
                int sizeBeforeBatch = items.size();
                for (JsonNode node : rollData) {
                    long ctime = node.path("ctime").asLong(0);
                    if (ctime > 0 && ctime < oldest) {
                        oldest = ctime;
                    }
                    if (items.size() >= count) {
                        break;
                    }
                    try {
                        LocalDateTime time = ctime > 0
                                ? LocalDateTime.ofInstant(Instant.ofEpochSecond(ctime), ZONE)
                                : LocalDateTime.now(ZONE);
                        String level = node.path("level").asText("");
                        String content = stripHtml(node.path("content").asText(""));
                        if (content.isBlank()) continue;
                        items.add(new TelegraphItem(time.format(HHMM), level, content));
                    } catch (Exception ignoreRow) {
                        log.debug("Skip malformed telegraph row");
                    }
                }
                if (items.size() == sizeBeforeBatch || oldest >= lastTime) {
                    break; // 本批无有效新增或 last_time 未回退，避免死循环
                }
                lastTime = oldest;
            }
        } catch (Exception e) {
            log.error("CLS telegraph fetch failed: {}", e.getMessage());
        }
        return items;
    }

    /**
     * 构建宏观快讯上下文 (24h 全量，重要快讯标注)
     * 供消息面 Agent 做宏观大势分析
     */
    public String buildMacroNewsContext() {
        List<TelegraphItem> telegraphs = fetchTelegraphs(50);
        if (telegraphs.isEmpty()) {
            log.info("No CLS telegraph data available");
            return null;
        }
        StringBuilder sb = new StringBuilder("=== 财联社24小时快讯 (宏观大势) ===\n\n");
        int marked = 0;
        for (TelegraphItem item : telegraphs) {
            if ("S".equals(item.level())) {
                sb.append("【重要】[").append(item.time()).append("] ").append(item.content()).append("\n");
                marked++;
            } else {
                sb.append("[").append(item.time()).append("] ").append(item.content()).append("\n");
            }
        }
        sb.append("\n共 ").append(telegraphs.size()).append(" 条，其中重要快讯 ").append(marked).append(" 条\n");
        return sb.toString();
    }

    // ===== 签名与工具 =====

    /** 组装带签名的请求 URL: sign = md5(sha1(参数按 key 排序拼接)) */
    static String signedUrl(long lastTime, int rn) {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app", "CailianpressWeb");
        params.put("category", "");
        params.put("last_time", String.valueOf(lastTime));
        params.put("os", "web");
        params.put("refresh_type", "1");
        params.put("rn", String.valueOf(rn));
        params.put("sv", SV);
        params.put("sign", md5(sha1(joinParams(params))));

        StringBuilder url = new StringBuilder(TELEGRAPH_URL).append("?");
        boolean first = true;
        for (var entry : params.entrySet()) {
            if (!first) url.append("&");
            url.append(entry.getKey()).append("=")
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
            first = false;
        }
        return url.toString();
    }

    /** 参数按 key 字母序拼接: a=1&b=2&c=3 */
    private static String joinParams(TreeMap<String, String> params) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (var entry : params.entrySet()) {
            if (!first) sb.append("&");
            sb.append(entry.getKey()).append("=").append(entry.getValue());
            first = false;
        }
        return sb.toString();
    }

    private static String sha1(String input) {
        return hexDigest(input, "SHA-1");
    }

    private static String md5(String input) {
        return hexDigest(input, "MD5");
    }

    private static String hexDigest(String input, String algorithm) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Digest failed: " + algorithm, e);
        }
    }

    private static String stripHtml(String html) {
        if (html == null) return "";
        return html.replaceAll("<[^>]+>", "").replace("&nbsp;", " ")
                .replace("&amp;", "&").replace("&quot;", "\"").trim();
    }
}
