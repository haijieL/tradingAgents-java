package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

class ClsTelegraphProviderTest {

    private final ClsTelegraphProvider provider = new ClsTelegraphProvider();

    /** roll_data 行: 第一行 level=S 其余 level=C，content 带 HTML 供 stripHtml 验证 */
    private static JsonNode rollJson(int... ctimes) throws Exception {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < ctimes.length; i++) {
            if (i > 0) rows.append(',');
            rows.append("{\"ctime\":").append(ctimes[i])
                    .append(",\"level\":\"").append(i == 0 ? "S" : "C").append("\",")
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
