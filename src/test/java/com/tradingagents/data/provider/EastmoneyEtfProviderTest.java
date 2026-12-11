package com.tradingagents.data.provider;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EastmoneyEtfProviderTest {

    /** jbgk_510300.html 线性化后的关键字段片段（实测页面内容） */
    private static final String LINEARIZED =
            "|基金全称|华泰柏瑞沪深300交易型开放式指数证券投资基金|基金简称|沪深300ETF华泰柏瑞"
                    + "|基金类型|指数型-股票|发行日期|2012年04月05日|管理人|华泰柏瑞基金|托管人|工商银行"
                    + "|管理费率|0.15%（每年）|托管费率|0.05%（每年）|跟踪标的|沪深300指数"
                    + "|成立日期：|2012-05-04|成立日期/规模|2012年05月04日 / 329.686亿份"
                    + "|净资产规模|1,068.79亿元（截止至：2026年09月30日）|份额规模|241.1959亿份|";

    @Test
    void extractsOverviewFieldsFromLinearizedPage() {
        Map<String, String> result = new HashMap<>();
        EastmoneyEtfProvider.putAfterKeyword(result, LINEARIZED, "fundType", "基金类型");
        EastmoneyEtfProvider.putAfterKeyword(result, LINEARIZED, "trackIndex", "跟踪标的");
        EastmoneyEtfProvider.putAfterKeyword(result, LINEARIZED, "management", "管理人");
        EastmoneyEtfProvider.putAfterKeyword(result, LINEARIZED, "custodian", "托管人");
        EastmoneyEtfProvider.putFoundDate(result, LINEARIZED);
        EastmoneyEtfProvider.putFee(result, LINEARIZED, "managementFee", "管理费率");
        EastmoneyEtfProvider.putFee(result, LINEARIZED, "custodianFee", "托管费率");
        EastmoneyEtfProvider.putFundScale(result, LINEARIZED);

        assertThat(result)
                .containsEntry("fundType", "指数型-股票")
                .containsEntry("trackIndex", "沪深300指数")
                .containsEntry("management", "华泰柏瑞基金")
                .containsEntry("custodian", "工商银行")
                .containsEntry("foundDate", "2012-05-04")
                .containsEntry("managementFee", "0.15")
                .containsEntry("custodianFee", "0.05")
                .containsEntry("fundScale", "241.1959亿");
    }

    @Test
    void feeWithNoNumberIsSkipped() {
        Map<String, String> result = new HashMap<>();
        EastmoneyEtfProvider.putFee(result, "|管理费率|---（每年）|", "managementFee", "管理费率");
        assertThat(result).doesNotContainKey("managementFee");
    }

    @Test
    void normalizesCnDateText() {
        assertThat(EastmoneyEtfProvider.normalizeCnDate("2012年05月04日")).isEqualTo("2012-05-04");
        assertThat(EastmoneyEtfProvider.normalizeCnDate("2012-05-04")).isEqualTo("2012-05-04");
        assertThat(EastmoneyEtfProvider.normalizeCnDate("2012/05/04")).isEqualTo("2012-05-04");
    }

    @Test
    void etfSecidFollowsPrefixMapping() {
        assertThat(EastmoneyEtfProvider.etfSecid("510300")).isEqualTo("1.510300");
        assertThat(EastmoneyEtfProvider.etfSecid("159915")).isEqualTo("0.159915");
        assertThat(EastmoneyEtfProvider.etfSecid("588000")).isEqualTo("1.588000");
    }
}
