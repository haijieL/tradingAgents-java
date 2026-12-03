package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.util.JsonHttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

class TencentDataProviderTest {

    private final TencentDataProvider provider = new TencentDataProvider();

    /** 行格式: [date, open, close, high, low, volume] (注意顺序与东财不同) */
    private static JsonNode tencentJson(String node) throws Exception {
        return JsonHttpClient.mapper().readTree("{\"code\":0,\"data\":{\"sh600519\":{"
                + "\"" + node + "\":[[\"2026-11-27\",\"1460.0\",\"1465.0\",\"1470.0\",\"1455.0\",\"35000.0\"]]"
                + "}}}");
    }

    private List<KlineRecord> fetchWithJson(String node, int klt) throws Exception {
        JsonNode json = tencentJson(node);
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenReturn(json);
            return provider.fetchKlineDataBySecid("sh600519", 68, klt);
        }
    }

    private static void assertRow(List<KlineRecord> records) {
        assertThat(records).hasSize(1);
        KlineRecord r = records.get(0);
        assertThat(r.tradeDate()).isEqualTo(LocalDate.parse("2026-11-27"));
        assertThat(r.open()).isEqualByComparingTo(new BigDecimal("1460.0"));
        assertThat(r.close()).isEqualByComparingTo(new BigDecimal("1465.0"));
        assertThat(r.high()).isEqualByComparingTo(new BigDecimal("1470.0"));
        assertThat(r.low()).isEqualByComparingTo(new BigDecimal("1455.0"));
        assertThat(r.volume()).isEqualTo(35000L);
        // 腾讯源不返回 amount/changePct/amplitude/changeAmt/turnover, 落库时靠 COALESCE 保留旧值
        assertThat(r.amount()).isNull();
        assertThat(r.changePct()).isNull();
        assertThat(r.amplitude()).isNull();
        assertThat(r.changeAmt()).isNull();
        assertThat(r.turnover()).isNull();
    }

    @Test
    void parsesDailyRowsFromQfqDayNode() throws Exception {
        assertRow(fetchWithJson("qfqday", 101));
    }

    @Test
    void parsesWeeklyRowsFromQfqWeekNode() throws Exception {
        assertRow(fetchWithJson("qfqweek", 102));
    }

    @Test
    void parsesMonthlyRowsFromQfqMonthNode() throws Exception {
        assertRow(fetchWithJson("qfqmonth", 103));
    }

    @Test
    void fallsBackToUnadjustedPeriodNode() throws Exception {
        assertRow(fetchWithJson("week", 102));
    }
}
