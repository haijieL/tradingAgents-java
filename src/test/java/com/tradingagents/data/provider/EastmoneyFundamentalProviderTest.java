package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.provider.EastmoneyFundamentalProvider.FundamentalData;
import com.tradingagents.data.util.JsonHttpClient;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

class EastmoneyFundamentalProviderTest {

    private final EastmoneyFundamentalProvider provider = new EastmoneyFundamentalProvider();

    /** 盈利股快照：PE/PB 以 ×100 整数下发，其余为真实值 */
    private static final JsonNode SNAPSHOT = parse("""
            {"rc":0,"data":{"f57":"600519","f58":"贵州茅台","f127":"白酒Ⅱ",
            "f116":1927625828742,"f117":1927625828742,
            "f162":2243,"f163":2342,"f164":2346,"f167":806,
            "f173":24.47,"f183":133283652508.95,"f186":89.581093798,"f187":50.9404935478,"f188":11.9015685357}}
            """);

    private static final JsonNode RATIO = parse("""
            {"success":true,"result":{"pages":104,"count":104,"data":[
            {"REPORT_DATE":"2026-09-30 00:00:00","ZZCJLL":21.4476392899,"LD":7.186652766903,
            "SD":5.550459004164,"XJLLB":2.240347601531}]}}
            """);

    /** 亏损股快照：两种 PE 以 "-" 下发 */
    private static final JsonNode LOSS_SNAPSHOT = parse("""
            {"rc":0,"data":{"f57":"920819","f58":"诺思兰德","f127":"生物制品",
            "f116":3039998400,"f162":"-","f163":"-","f164":"-","f167":65,
            "f173":-1.49,"f183":3901373190.99,"f187":-28.36,"f188":56.6821467705}}
            """);

    private static final JsonNode EMPTY_RATIO = parse("""
            {"success":false,"code":9201,"message":"返回数据为空","result":null}
            """);

    /** 金融类公司：流动/速动/现金比率为 null */
    private static final JsonNode BANK_RATIO = parse("""
            {"success":true,"result":{"data":[
            {"REPORT_DATE":"2026-09-30 00:00:00","ZZCJLL":0.6598007717,"LD":null,"SD":null,"XJLLB":null}]}}
            """);

    private static final JsonNode NULL_DATA = parse("{\"rc\":0,\"data\":null}");

    @Test
    void mapsSnapshotValuationFinanceAndLatestReportRatios() {
        List<String> urls = new ArrayList<>();
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                String url = inv.getArgument(0);
                urls.add(url);
                return url.contains("RPT_F10_FINANCE_MAINFINADATA") ? RATIO : SNAPSHOT;
            });

            FundamentalData fd = provider.fetchFundamentalData("1.600519");

            assertThat(fd.code).isEqualTo("600519");
            assertThat(fd.name).isEqualTo("贵州茅台");
            assertThat(fd.industry).isEqualTo("白酒Ⅱ");
            assertThat(fd.totalMarketCapYi).isEqualByComparingTo("19276.26");
            assertThat(fd.floatMarketCapYi).isEqualByComparingTo("19276.26");
            assertThat(fd.peStatic).isEqualByComparingTo("23.42");
            assertThat(fd.peTtm).isEqualByComparingTo("23.46");
            assertThat(fd.pb).isEqualByComparingTo("8.06");
            assertThat(fd.roe).isEqualByComparingTo("24.47");
            assertThat(fd.grossMargin).isEqualByComparingTo("89.581093798");
            assertThat(fd.netMargin).isEqualByComparingTo("50.9404935478");
            assertThat(fd.debtToAsset).isEqualByComparingTo("11.9015685357");
            assertThat(fd.operatingRevenueYi).isEqualByComparingTo("1332.84");
            assertThat(fd.roa).isEqualByComparingTo("21.4476392899");
            assertThat(fd.currentRatio).isEqualByComparingTo("7.186652766903");
            assertThat(fd.quickRatio).isEqualByComparingTo("5.550459004164");
            assertThat(fd.cashRatio).isEqualByComparingTo("2.240347601531");
            // 比率请求按 6 位代码取最新报告期一行
            assertThat(urls).hasSize(2);
            assertThat(urls.get(1))
                    .contains("sortTypes=-1&sortColumns=REPORT_DATE")
                    .contains("filter=(SECURITY_CODE%3D%22600519%22)");
        }
    }

    @Test
    void lossStockKeepsSnapshotWhenPeIsDash() {
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString()))
                    .thenAnswer(inv -> inv.<String>getArgument(0).contains("RPT_F10") ? EMPTY_RATIO : LOSS_SNAPSHOT);

            FundamentalData fd = provider.fetchFundamentalData("0.920819");

            assertThat(fd).isNotNull();
            assertThat(fd.peStatic).isNull();
            assertThat(fd.peTtm).isNull();
            assertThat(fd.pb).isEqualByComparingTo("0.65");
            assertThat(fd.roe).isEqualByComparingTo("-1.49");
            assertThat(fd.debtToAsset).isEqualByComparingTo("56.6821467705");
            assertThat(fd.operatingRevenueYi).isEqualByComparingTo("39.01");
            // 比率接口无数据行 → 比率字段保持缺失
            assertThat(fd.roa).isNull();
            assertThat(fd.currentRatio).isNull();
        }
    }

    @Test
    void ratioFailureDoesNotDropSnapshot() {
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                String url = inv.getArgument(0);
                if (url.contains("RPT_F10")) {
                    throw new RuntimeException("connection reset");
                }
                return SNAPSHOT;
            });

            FundamentalData fd = provider.fetchFundamentalData("1.600519");

            assertThat(fd.peTtm).isEqualByComparingTo("23.46");
            assertThat(fd.debtToAsset).isEqualByComparingTo("11.9015685357");
            assertThat(fd.roa).isNull();
            assertThat(fd.currentRatio).isNull();
            assertThat(fd.quickRatio).isNull();
            assertThat(fd.cashRatio).isNull();
        }
    }

    @Test
    void returnsNullWithoutRatioRequestWhenSnapshotMissing() {
        List<String> urls = new ArrayList<>();
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString())).thenAnswer(inv -> {
                urls.add(inv.getArgument(0));
                return NULL_DATA;
            });

            // 空 data 视为疑似限流：重试一次后仍缺失才返回 null，且不发起比率请求
            assertThat(provider.fetchFundamentalData("1.600519")).isNull();
            assertThat(urls).hasSize(2);
            assertThat(urls).allMatch(u -> u.contains("api/qt/stock/get"));
        }
    }

    @Test
    void financialCompanyHasNoLiquidityRatios() {
        try (MockedStatic<JsonHttpClient> http = mockStatic(JsonHttpClient.class)) {
            http.when(() -> JsonHttpClient.getJson(anyString()))
                    .thenAnswer(inv -> inv.<String>getArgument(0).contains("RPT_F10") ? BANK_RATIO : SNAPSHOT);

            FundamentalData fd = provider.fetchFundamentalData("0.000001");

            assertThat(fd.roa).isEqualByComparingTo("0.6598007717");
            assertThat(fd.currentRatio).isNull();
            assertThat(fd.quickRatio).isNull();
            assertThat(fd.cashRatio).isNull();
        }
    }

    /** fixture 在进入 mockStatic 前预解析——mock 生效期间 mapper() 也会被 mock */
    private static JsonNode parse(String text) {
        try {
            return JsonHttpClient.mapper().readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
