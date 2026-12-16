package com.tradingagents.core.graph;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 结构化产出质量判定：合格中文研报放行，空白/无标题碎片/英文旁白拦截，
 * 以英文缩写开头的正常正文不误杀。
 */
class ReportQualityTest {

    @Test
    void acceptsWellFormedChineseReport() {
        String report = """
                ## 操作方向
                基于四份研报综合判断，方向为持有。
                ## 价格区间（入场区间）
                入场区间 1680-1700 元。
                """;
        assertThat(ReportQuality.isAcceptable(report)).isTrue();
        assertThat(ReportQuality.rejectReason(report)).isNull();
    }

    @Test
    void rejectsBlankText() {
        assertThat(ReportQuality.isAcceptable(null)).isFalse();
        assertThat(ReportQuality.isAcceptable("   ")).isFalse();
        assertThat(ReportQuality.rejectReason(null)).isEqualTo("blank");
    }

    @Test
    void rejectsFragmentWithoutHeading() {
        String fragment = "看好后市，建议持有，目标价 1700 元。";
        assertThat(ReportQuality.isAcceptable(fragment)).isFalse();
        assertThat(ReportQuality.rejectReason(fragment)).isEqualTo("no-markdown-heading");
    }

    @Test
    void rejectsEnglishAside() {
        String aside = """
                Okay, I will analyze the stock based on the provided research reports and \
                market data before writing the final report. The reports show mixed signals \
                about the company's fundamentals.
                ## 操作方向
                持有。
                """;
        assertThat(ReportQuality.isAcceptable(aside)).isFalse();
        assertThat(ReportQuality.rejectReason(aside)).isEqualTo("english-aside");
    }

    @Test
    void abbreviationLeadingReportIsNotMisjudged() {
        String report = """
                PE(TTM)为23.46，PB为8.06。综合估值与基本面，建议持有。
                ## 操作方向
                持有。
                ## 止损位（铁律）
                跌破 1600 元止损。
                """;
        assertThat(ReportQuality.isAcceptable(report)).isTrue();
    }
}
