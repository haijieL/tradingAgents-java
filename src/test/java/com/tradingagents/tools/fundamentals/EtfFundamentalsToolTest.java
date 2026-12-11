package com.tradingagents.tools.fundamentals;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyEtfProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

class EtfFundamentalsToolTest {

    private EastmoneyEtfProvider etf;
    private EastmoneyDataProvider eastmoney;
    private EtfFundamentalsTool tool;

    @BeforeEach
    void setUp() {
        etf = Mockito.mock(EastmoneyEtfProvider.class);
        eastmoney = Mockito.mock(EastmoneyDataProvider.class);
        tool = new EtfFundamentalsTool(etf, eastmoney);
    }

    private static KlineRecord bar(LocalDate date, String close, String pct) {
        return new KlineRecord(date, new BigDecimal("4.000"), new BigDecimal("4.100"),
                new BigDecimal("3.990"), new BigDecimal(close), 1_000_000L,
                new BigDecimal("4444856259"), new BigDecimal(pct), new BigDecimal("1.0"),
                new BigDecimal("0.024"), new BigDecimal("1.40"));
    }

    private void stubHappyPath() {
        when(etf.quote("510300")).thenReturn(new EastmoneyEtfProvider.EtfQuote(
                "510300", "沪深300ETF华泰柏瑞", "4.067", "-0.64", "10973909", "4444856259"));
        when(etf.navRows("510300", 5)).thenReturn(List.of(
                new EastmoneyEtfProvider.NavRow("2026-12-10", "4.0932", "1.8448", "0.53", "场内买入", "场内卖出"),
                new EastmoneyEtfProvider.NavRow("2026-12-09", "4.0716", "1.8368", "-0.44", "场内买入", "场内卖出")));
        when(etf.overview("510300")).thenReturn(Map.of(
                "fundType", "指数型-股票",
                "trackIndex", "沪深300指数",
                "management", "华泰柏瑞基金",
                "custodian", "工商银行",
                "foundDate", "2012-05-04",
                "managementFee", "0.15",
                "custodianFee", "0.05",
                "fundScale", "241.1959亿"));
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt())).thenReturn(List.of(
                bar(LocalDate.parse("2026-12-03"), "4.010", "0.10"),
                bar(LocalDate.parse("2026-12-04"), "4.020", "0.30"),
                bar(LocalDate.parse("2026-12-08"), "4.089", "0.49"),
                bar(LocalDate.parse("2026-12-09"), "4.069", "-0.46"),
                bar(LocalDate.parse("2026-12-10"), "4.093", "0.59"),
                bar(LocalDate.parse("2026-12-11"), "4.067", "-0.64")));
    }

    @Test
    void rejectsNonSixDigitCode() {
        assertThat(tool.get_etf_fundamentals("abc", null, null, null))
                .isEqualTo("❌ 无效的 ETF 代码: abc，请输入 6 位数字（如 510050、159919）");
    }

    @Test
    void rejectsNonEtfPrefix() {
        assertThat(tool.get_etf_fundamentals("600519", null, null, null))
                .isEqualTo("❌ 600519 不是 ETF 代码。ETF 代码通常为 50/51/52 开头（沪市）或 15/16 开头（深市）");
    }

    @Test
    void reportMatchesCnTemplate() {
        stubHappyPath();
        String out = tool.get_etf_fundamentals("510300", null, null, "2026-12-11");

        String premium = String.format(Locale.US, "%.4f", (4.067 / 4.0932 - 1) * 100);
        assertThat(out)
                .startsWith("# 510300 ETF 基本面分析数据\n")
                .contains("**分析日期**: 2026-12-11")
                .contains("- 名称: 沪深300ETF华泰柏瑞")
                .contains("- 代码: 510300")
                .contains("- 完整代码: 510300.SH")
                .contains("- 基金类型: 指数型-股票")
                .contains("- 跟踪指数: 沪深300指数")
                .contains("- 管理人: 华泰柏瑞基金")
                .contains("- 托管人: 工商银行")
                .contains("- 成立日期: 2012-05-04")
                .contains("- 上市日期: -")
                .contains("- 最新价: 4.067 元")
                .contains("- 涨跌幅: -0.64%")
                .contains("- 成交量: 10973909 手")
                .contains("- 成交额: 4444856259 元")
                .contains("- 规模: 241.1959亿 份")
                .contains("- 单位净值: 4.0932")
                .contains("- 累计净值: 1.8448")
                .contains("- 净值日期: 2026-12-10")
                .contains("- 场内市价: 4.067")
                .contains("- 折溢价率: " + premium + "%")
                .contains("- 净值增长率: 0.53%")
                .contains("- 管理费: 0.15%")
                .contains("- 托管费: 0.05%")
                .contains("- 起购金额: -")
                .contains("- 申购开始日: -")
                .contains("- 赎回开始日: -")
                .contains("- 申购状态: 场内买入")
                .contains("- 赎回状态: 场内卖出")
                .contains("- 投资类型: -")
                .contains("- 基金状态: -")
                .contains("- 跟踪误差: 暂无直接数据源")
                .contains("- 申赎清单结构: 暂无直接数据源")
                .contains("- 2026-12-10: 收盘 4.093, 涨跌幅 0.59%")
                .contains("- 2026-12-11: 收盘 4.067, 涨跌幅 -0.64%")
                .endsWith("*说明: ETF 无 PE/PB/ROE 等个股估值指标，分析时请关注净值、规模、费率、折溢价、申赎状态、跟踪指数等。跟踪误差与申赎清单结构当前暂无直接数据源。*");
    }

    @Test
    void recentTrendShowsLatestFiveAscending() {
        stubHappyPath();
        String out = tool.get_etf_fundamentals("510300", null, null, "2026-12-11");
        int first = out.indexOf("- 2026-12-08: 收盘 4.089, 涨跌幅 0.49%");
        int last = out.indexOf("- 2026-12-11: 收盘 4.067, 涨跌幅 -0.64%");
        assertThat(first).isGreaterThan(0);
        assertThat(last).isGreaterThan(first);
        assertThat(out).doesNotContain("2026-12-03: 收盘");
    }

    @Test
    void missingQuoteEmitsRealtimeWarning() {
        when(etf.quote("510300")).thenReturn(null);
        when(etf.navRows("510300", 5)).thenReturn(List.of());
        when(etf.overview("510300")).thenReturn(Map.of());
        when(eastmoney.fetchKlinesBySecid(anyString(), anyInt(), anyInt())).thenReturn(List.of());

        String out = tool.get_etf_fundamentals("510300", null, null, null);
        assertThat(out)
                .contains("## 当前行情\n⚠️ 未能获取实时数据，请检查网络或数据源。")
                .contains("## 近期走势\n⚠️ 未能获取历史数据。");
    }

    @Test
    void normalizesSymbolWithSuffixAndPrefix() {
        stubHappyPath();
        String out = tool.get_etf_fundamentals("SH510300", null, null, null);
        assertThat(out).startsWith("# SH510300 ETF 基本面分析数据");
        Mockito.verify(etf).quote(eq("510300"));
    }
}
