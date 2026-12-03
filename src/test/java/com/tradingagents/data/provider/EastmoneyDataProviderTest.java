package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.util.JsonHttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

class EastmoneyDataProviderTest {

    private final EastmoneyDataProvider provider = new EastmoneyDataProvider();

    @Test
    void klineUrlDerivesBegAndEndDateRangeFromDays() {
        LocalDate today = LocalDate.now();

        String url = EastmoneyDataProvider.klineUrl("1.600519", 101, 120);

        assertThat(url)
                .contains("secid=1.600519")
                .contains("klt=101")
                .contains("beg=" + today.minusDays(120).format(DateTimeFormatter.BASIC_ISO_DATE))
                .contains("end=" + today.format(DateTimeFormatter.BASIC_ISO_DATE));
    }

    /** 行格式: date,open,close,high,low,volume,amount,amplitude,changePct,changeAmt,turnover */
    @Test
    void parsesAllElevenKlineColumnsIntoRecord() throws Exception {
        JsonNode json = JsonHttpClient.mapper().readTree("{\"data\":{\"klines\":["
                + "\"2026-11-27,1460.00,1465.00,1470.00,1455.00,35000,51000000.00,"
                + "1.03,0.34,5.00,0.28\"]}}");

        List<KlineRecord> records;
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenReturn(json);
            records = provider.fetchKlines("600519", 120, EastmoneyDataProvider.KLT_DAILY);
        }

        assertThat(records).hasSize(1);
        KlineRecord r = records.get(0);
        assertThat(r.tradeDate()).isEqualTo(LocalDate.parse("2026-11-27"));
        assertThat(r.open()).isEqualByComparingTo("1460.00");
        assertThat(r.close()).isEqualByComparingTo("1465.00");
        assertThat(r.high()).isEqualByComparingTo("1470.00");
        assertThat(r.low()).isEqualByComparingTo("1455.00");
        assertThat(r.volume()).isEqualTo(35000L);
        assertThat(r.amount()).isEqualByComparingTo("51000000.00");
        assertThat(r.changePct()).isEqualByComparingTo("0.34");
        assertThat(r.amplitude()).isEqualByComparingTo("1.03");
        assertThat(r.changeAmt()).isEqualByComparingTo("5.00");
        assertThat(r.turnover()).isEqualByComparingTo("0.28");
    }
}
