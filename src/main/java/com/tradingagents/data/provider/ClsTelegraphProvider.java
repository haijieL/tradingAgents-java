package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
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
 *  - NewsQueryTool / ChinaNewsTool: item.content() / item.level() / item.time()
 *  - ClsTelegraphTool.getMacroNews / AnalysisService: clsProvider.buildMacroNewsContext()
 */
@Slf4j
@Component
public class ClsTelegraphProvider {

    private static final String TELEGRAPH_URL = "https://www.cls.cn/v1/roll/get_roll_list";
    private static final String SV = "8.7.9";
    /** 服务端单次条数上限，rn 超过实测返回空列表 */
    private static final int MAX_RN_PER_REQUEST = 50;
    /** 24 小时窗口回翻分页的页数护栏 */
    private static final int MAX_WINDOW_PAGES = 24;
    /** 快讯重要档（接口当前仅发 B/C 两档，B 为重要快讯） */
    private static final String IMPORTANT_LEVEL = "B";
    /** 宏观快讯上下文尾部附带的最新普通快讯条数 */
    private static final int LATEST_TAIL_LIMIT = 20;
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 快讯条目 */
    public record TelegraphItem(String time, String level, String content) {}

    /**
     * 拉取最近 count 条快讯 (时间倒序)；单次服务端上限 50 条，超出按 last_time 向回翻页补齐
     */
    public List<TelegraphItem> fetchTelegraphs(int count) {
        return fetchTelegraphs(count, 0L);
    }

    /**
     * 拉取最近 24 小时的快讯 (时间倒序)；按 last_time 向回翻页至窗口边界，页数护栏防极端
     */
    public List<TelegraphItem> fetchTelegraphsLast24h() {
        long cutoff = Instant.now().minus(Duration.ofHours(24)).getEpochSecond();
        return fetchTelegraphs(0, cutoff);
    }

    /** count>0 按条数封顶，cutoffEpoch>0 按时间边界封顶；翻页遇空页、未回退或触界即停 */
    private List<TelegraphItem> fetchTelegraphs(int count, long cutoffEpoch) {
        List<TelegraphItem> items = new ArrayList<>();
        if (count <= 0 && cutoffEpoch <= 0) {
            return items;
        }
        try {
            long lastTime = Instant.now().getEpochSecond();
            int pages = 0;
            while (count <= 0 || items.size() < count) {
                if (cutoffEpoch > 0 && ++pages > MAX_WINDOW_PAGES) {
                    break;
                }
                int rn = count > 0 ? Math.min(count - items.size(), MAX_RN_PER_REQUEST) : MAX_RN_PER_REQUEST;
                JsonNode root = JsonHttpClient.getJson(signedUrl(lastTime, rn));
                JsonNode rollData = root.path("data").path("roll_data");
                if (!rollData.isArray() || rollData.size() == 0) {
                    break;
                }
                long oldest = lastTime;
                int sizeBeforeBatch = items.size();
                boolean beforeCutoff = false;
                for (JsonNode node : rollData) {
                    long ctime = node.path("ctime").asLong(0);
                    if (ctime > 0 && ctime < oldest) {
                        oldest = ctime;
                    }
                    if (count > 0 && items.size() >= count) {
                        break;
                    }
                    if (cutoffEpoch > 0 && ctime > 0 && ctime < cutoffEpoch) {
                        beforeCutoff = true;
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
                if (beforeCutoff || items.size() == sizeBeforeBatch || oldest >= lastTime) {
                    break; // 本批无有效新增、last_time 未回退或已到窗口边界，避免死循环
                }
                lastTime = oldest;
            }
        } catch (Exception e) {
            log.error("CLS telegraph fetch failed: {}", e.getMessage());
        }
        return items;
    }

    /**
     * 构建宏观快讯上下文：近 24 小时全量回看，输出重要快讯（level=B）全集 + 最新普通快讯 + 总量统计
     * 供消息面 Agent 做宏观大势分析
     */
    public String buildMacroNewsContext() {
        List<TelegraphItem> telegraphs = fetchTelegraphsLast24h();
        if (telegraphs.isEmpty()) {
            log.info("No CLS telegraph data available");
            return null;
        }
        List<TelegraphItem> important = telegraphs.stream()
                .filter(item -> IMPORTANT_LEVEL.equals(item.level()))
                .toList();
        StringBuilder sb = new StringBuilder("=== 财联社24小时快讯 (宏观大势) ===\n\n");
        if (important.isEmpty()) {
            sb.append("（近24小时无重要级快讯）\n");
        } else {
            for (TelegraphItem item : important) {
                sb.append("【重要】[").append(item.time()).append("] ").append(item.content()).append("\n");
            }
        }
        sb.append("\n最新动态:\n");
        telegraphs.stream()
                .filter(item -> !IMPORTANT_LEVEL.equals(item.level()))
                .limit(LATEST_TAIL_LIMIT)
                .forEach(item -> sb.append("[").append(item.time()).append("] ").append(item.content()).append("\n"));
        sb.append("\n共 ").append(telegraphs.size()).append(" 条（近24小时），其中重要 ")
                .append(important.size()).append(" 条\n");
        log.info("Macro news context built: total={}, important={}", telegraphs.size(), important.size());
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
