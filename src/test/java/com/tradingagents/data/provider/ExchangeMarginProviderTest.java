package com.tradingagents.data.provider;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangeMarginProviderTest {

    private static final String SSE_BODY = """
            {"pageHelp":{"beginPage":1,"cacheSize":1,"data":[
              {"opDate":"20261210","rqmcl":67356041,"rqyl":3368835017,"rqylje":19223871943,
               "rzche":96296076246,"rzmre":101728322932,"rzrqjyzl":1173750452308,"rzye":1154526580365},
              {"opDate":"20261209","rqylje":19472077242,"rzche":74898156689,"rzmre":75585825770,
               "rzrqjyzl":1168566410900,"rzye":1149094333658}
            ]}}""";

    @Test
    void parsesSseRowsWithYuanUnits() {
        List<ExchangeMarginProvider.MarginRow> rows = ExchangeMarginProvider.parseSse(
                SSE_BODY, ExchangeMarginProvider.SSE);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).opDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(rows.get(0).exchange()).isEqualTo(ExchangeMarginProvider.SSE);
        assertThat(rows.get(0).rzyeYuan()).isEqualTo(1154526580365.0);
        assertThat(rows.get(0).rqyeYuan()).isEqualTo(19223871943.0);
        assertThat(rows.get(0).rzrqyeYuan()).isEqualTo(1173750452308.0);
    }

    @Test
    void szseConvertsCommaSeparatedYiToYuan() {
        assertThat(ExchangeMarginProvider.szseYiToYuan("10,440.50")).isEqualTo(10440.50 * 1e8);
        assertThat(ExchangeMarginProvider.szseYiToYuan("0.00")).isEqualTo(0.0);
        assertThat(ExchangeMarginProvider.szseYiToYuan(null)).isEqualTo(0.0);
        assertThat(ExchangeMarginProvider.szseYiToYuan("")).isEqualTo(0.0);
    }

    @Test
    void parsesBseJsonpRow() {
        String body = "cb([[{\"rzmre\":509843832,\"rzmreRound\":\"50984.38\","
                + "\"rzye\":7403523309,\"rzyeRound\":\"740352.33\","
                + "\"rqye\":152743,\"rqyeRound\":\"15.27\","
                + "\"rqyl\":9199,\"rqmcl\":0,\"rzrqye\":7403676052,\"rzrqyeRound\":\"740367.61\","
                + "\"zqdm\":\"999999\"}]])";
        ExchangeMarginProvider.MarginRow row = ExchangeMarginProvider.parseBseRow(
                body, LocalDate.of(2026, 12, 10));
        assertThat(row).isNotNull();
        assertThat(row.exchange()).isEqualTo(ExchangeMarginProvider.BSE);
        assertThat(row.rzyeYuan()).isEqualTo(7403523309.0);
        assertThat(row.rqyeYuan()).isEqualTo(152743.0);
        assertThat(row.rzrqyeYuan()).isEqualTo(7403676052.0);
    }

    @Test
    void bseEmptyListYieldsNullRow() {
        assertThat(ExchangeMarginProvider.parseBseRow("cb([[]])", LocalDate.now())).isNull();
        assertThat(ExchangeMarginProvider.parseBseRow(null, LocalDate.now())).isNull();
        assertThat(ExchangeMarginProvider.parseBseRow("not-jsonp", LocalDate.now())).isNull();
    }
}
