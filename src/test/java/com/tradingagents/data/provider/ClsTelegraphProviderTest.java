package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

class ClsTelegraphProviderTest {

    private final ClsTelegraphProvider provider = new ClsTelegraphProvider();

    /** roll_data 行: 第一行 level=S 其余 level=C，content 带 HTML 供 stripHtml 验证 */
    private static JsonNode rollJson(int... ctimes) throws Exception {
        long[] times = new long[ctimes.length];
        for (int i = 0; i < ctimes.length; i++) {
            times[i] = ctimes[i];
        }
        return rollJson(null, times);
    }

    /** roll_data 行，level 逐行指定（levels 为 null 时沿用首行 S 其余 C 的旧约定） */
    private static JsonNode rollJson(String[] levels, long... ctimes) throws Exception {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < ctimes.length; i++) {
            if (i > 0) rows.append(',');
            String level = levels == null ? (i == 0 ? "S" : "C") : levels[i];
            rows.append("{\"ctime\":").append(ctimes[i])
                    .append(",\"level\":\"").append(level).append("\",")
                    .append("\"content\":\"<b>快讯</b>&nbsp;第").append(ctimes[i]).append("条\"}");
        }
        return JsonHttpClient.mapper().readTree("{\"errno\":0,\"data\":{\"roll_data\":[" + rows + "]}}");
    }

    @Test
    void fetchesFromRollEndpointAndParsesItems() throws Exception {
        JsonNode json = rollJson(1796108272, 1796104672);
        List<String> urls = new ArrayList<>();
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                urls.add(inv.getArgument(0));
                return json;
            });

            List<ClsTelegraphProvider.TelegraphItem> items = provider.fetchTelegraphs(2);

            assertThat(items).hasSize(2);
            assertThat(items.get(0).time()).isEqualTo("14:57");
            assertThat(items.get(0).level()).isEqualTo("S");
            assertThat(items.get(0).content()).isEqualTo("快讯 第1796108272条");
            assertThat(items.get(1).time()).isEqualTo("13:57");
            assertThat(items.get(1).level()).isEqualTo("C");
            assertThat(urls).hasSize(1);
            assertThat(urls.get(0))
                    .contains("/v1/roll/get_roll_list")
                    .contains("rn=2")
                    .contains("sv=8.7.9")
                    .contains("sign=");
        }
    }

    @Test
    void capsRnAt50AndPagesBackByLastTime() throws Exception {
        int newest = 1796108272;
        int[] firstBatch = new int[50];
        for (int i = 0; i < 50; i++) {
            firstBatch[i] = newest - i * 60;
        }
        JsonNode first = rollJson(firstBatch);
        JsonNode empty = rollJson();
        List<String> urls = new ArrayList<>();
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                urls.add(inv.getArgument(0));
                return urls.size() == 1 ? first : empty;
            });

            List<ClsTelegraphProvider.TelegraphItem> items = provider.fetchTelegraphs(120);

            assertThat(items).hasSize(50);
            assertThat(urls).hasSize(2);
            assertThat(urls.get(0)).contains("rn=50");
            assertThat(urls.get(1))
                    .contains("rn=50")
                    .contains("last_time=" + (newest - 49 * 60));
        }
    }

    @Test
    void buildsSignedUrlInParamOrder() {
        String url = ClsTelegraphProvider.signedUrl(1796104489, 5);
        String raw = "app=CailianpressWeb&category=&last_time=1796104489&os=web&refresh_type=1&rn=5&sv=8.7.9";
        assertThat(url).isEqualTo("https://www.cls.cn/v1/roll/get_roll_list"
                + "?app=CailianpressWeb&category=&last_time=1796104489&os=web&refresh_type=1&rn=5"
                + "&sign=" + md5Of(sha1Of(raw)) + "&sv=8.7.9");
    }

    @Test
    void returnsEmptyWhenFetchFails() {
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString()))
                    .thenThrow(new RuntimeException("connection reset"));
            assertThat(provider.fetchTelegraphs(20)).isEmpty();
        }
    }

    @Test
    void returnsEmptyWhenRollDataMissing() throws Exception {
        JsonNode signError = JsonHttpClient.mapper().readTree("{\"errno\":10012,\"msg\":\"签名错误\"}");
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenReturn(signError);
            assertThat(provider.fetchTelegraphs(20)).isEmpty();
        }
    }

    @Test
    void last24hWindowStopsAtCutoffBoundary() throws Exception {
        long now = Instant.now().getEpochSecond();
        long cutoff = now - 24 * 3600;
        JsonNode page1 = rollJson(new String[]{"B", "C", "B"}, now - 60, now - 120, now - 180);
        JsonNode page2 = rollJson(new String[]{"C", "C"}, cutoff - 60, cutoff - 120);
        List<String> urls = new ArrayList<>();
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                urls.add(inv.getArgument(0));
                return urls.size() == 1 ? page1 : page2;
            });

            List<ClsTelegraphProvider.TelegraphItem> items = provider.fetchTelegraphsLast24h();

            assertThat(items).hasSize(3);
            assertThat(urls).hasSize(2);
            assertThat(urls.get(0)).contains("rn=50");
            assertThat(urls.get(1)).contains("last_time=" + (now - 180));
        }
    }

    @Test
    void last24hWindowStopsAtPageGuard() throws Exception {
        long newest = Instant.now().getEpochSecond() - 60;
        JsonNode[] pages = new JsonNode[26];
        for (int p = 0; p < pages.length; p++) {
            long[] ctimes = new long[50];
            for (int i = 0; i < 50; i++) {
                ctimes[i] = newest - (p * 50L + i) * 60;
            }
            pages[p] = rollJson((String[]) null, ctimes);
        }
        List<String> urls = new ArrayList<>();
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                urls.add(inv.getArgument(0));
                return pages[urls.size() - 1];
            });

            List<ClsTelegraphProvider.TelegraphItem> items = provider.fetchTelegraphsLast24h();

            assertThat(urls).hasSize(24);
            assertThat(items).hasSize(1200);
        }
    }

    @Test
    void macroContextMarksImportantSectionAndLatestTail() throws Exception {
        long now = Instant.now().getEpochSecond();
        String[] levels = new String[29];
        long[] ctimes = new long[29];
        for (int i = 0; i < 28; i++) {
            levels[i] = (i % 9 == 0) ? "B" : "C";
            ctimes[i] = now - (i + 1) * 60L;
        }
        // 末行落在 24h 窗口外：翻页应在页内触界即停，单页取全
        levels[28] = "C";
        ctimes[28] = now - 25 * 3600L;
        JsonNode page = rollJson(levels, ctimes);
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenReturn(page);

            String context = provider.buildMacroNewsContext();

            assertThat(context).startsWith("=== 财联社24小时快讯 (宏观大势) ===");
            // 28 条中 i=0/9/18/27 为 B 级 → 4 条重要
            assertThat(context.split("【重要】\\[", -1)).hasSize(5);
            assertThat(context).contains("共 28 条（近24小时），其中重要 4 条");
            int latestAt = context.indexOf("最新动态:");
            assertThat(context.indexOf("【重要】")).isLessThan(latestAt);
            // 尾部只放普通快讯且截到 20 条
            String tail = context.substring(latestAt);
            assertThat(tail.split("\n\\[", -1)).hasSize(21);
        }
    }

    @Test
    void macroContextNotesWhenNoImportantItems() throws Exception {
        long now = Instant.now().getEpochSecond();
        JsonNode page = rollJson(new String[]{"C", "C", "C"}, now - 60, now - 120, now - 25 * 3600L);
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenReturn(page);

            String context = provider.buildMacroNewsContext();

            assertThat(context).contains("（近24小时无重要级快讯）");
            assertThat(context).contains("共 2 条（近24小时），其中重要 0 条");
        }
    }

    @Test
    void macroContextReturnsNullWhenFetchFails() {
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString()))
                    .thenThrow(new RuntimeException("connection reset"));
            assertThat(provider.buildMacroNewsContext()).isNull();
        }
    }

    private static String sha1Of(String input) {
        return hexOf("SHA-1", input);
    }

    private static String md5Of(String input) {
        return hexOf("MD5", input);
    }

    private static String hexOf(String algorithm, String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
