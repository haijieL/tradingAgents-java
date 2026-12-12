package com.tradingagents.tools.fundamentals;

import com.tradingagents.data.provider.EastmoneyFundamentalProvider.FundamentalData;
import com.tradingagents.tools.fundamentals.ChinaFundamentalsTool.Metrics;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class ChinaFundamentalsToolTest {

    @Test
    void fundamentalScoreFollowsCnThresholds() {
        Metrics m = new Metrics();
        m.put("roe", "18.0%");      // >15 → +1.5
        m.put("net_margin", "25.0%"); // >20 → +1.0
        assertThat(ChinaFundamentalsTool.calcFundamentalScore(m)).isEqualTo(7.5);

        Metrics mid = new Metrics();
        mid.put("roe", "12.0%");    // >10 → +1.0
        mid.put("net_margin", "N/A");
        assertThat(ChinaFundamentalsTool.calcFundamentalScore(mid)).isEqualTo(6.0);

        Metrics low = new Metrics();
        low.put("roe", "3.0%");
        low.put("net_margin", "1.0%");
        assertThat(ChinaFundamentalsTool.calcFundamentalScore(low)).isEqualTo(5.0);
    }

    @Test
    void valuationScoreFollowsCnThresholdsAndClamps() {
        Metrics cheap = new Metrics();
        cheap.put("pe", "10.0倍");  // <15 → +2.0
        cheap.put("pb", "1.0倍");   // <1.5 → +1.0
        assertThat(ChinaFundamentalsTool.calcValuationScore(cheap)).isEqualTo(8.0);

        Metrics expensive = new Metrics();
        expensive.put("pe", "60.0倍"); // >50 → -1.0
        expensive.put("pb", "6.0倍");  // >5 → -0.5
        assertThat(ChinaFundamentalsTool.calcValuationScore(expensive)).isEqualTo(3.5);

        Metrics missing = new Metrics();
        missing.put("pe", "N/A");
        missing.put("pb", "N/A");
        assertThat(ChinaFundamentalsTool.calcValuationScore(missing)).isEqualTo(5.0);
    }

    @Test
    void growthScoreAndRiskLevelFollowIndustryRules() {
        assertThat(ChinaFundamentalsTool.calcGrowthScore("软件开发")).isEqualTo(7.0);
        assertThat(ChinaFundamentalsTool.calcGrowthScore("互联网服务")).isEqualTo(7.0);
        assertThat(ChinaFundamentalsTool.calcGrowthScore("银行")).isEqualTo(5.5);
        assertThat(ChinaFundamentalsTool.calcGrowthScore("白酒")).isEqualTo(6.0);

        assertThat(ChinaFundamentalsTool.calcRiskLevel(new Metrics(), "银行")).isEqualTo("中等");
        assertThat(ChinaFundamentalsTool.calcRiskLevel(new Metrics(), "电子元件")).isEqualTo("中等");
        assertThat(ChinaFundamentalsTool.calcRiskLevel(new Metrics(), "科技股")).isEqualTo("较高");
        assertThat(ChinaFundamentalsTool.calcRiskLevel(new Metrics(), "白酒")).isEqualTo("中等");
    }

    @Test
    void investmentAdviceBands() {
        Metrics strong = new Metrics();
        strong.put("fundamental_score", 8.0);
        strong.put("valuation_score", 8.0);
        strong.put("growth_score", 7.0);
        assertThat(ChinaFundamentalsTool.investmentAdvice(strong)).contains("买入");

        Metrics neutral = new Metrics();
        neutral.put("fundamental_score", 6.5);
        neutral.put("valuation_score", 6.5);
        neutral.put("growth_score", 6.5);
        assertThat(ChinaFundamentalsTool.investmentAdvice(neutral)).contains("观望");

        Metrics weak = new Metrics();
        weak.put("fundamental_score", 4.0);
        weak.put("valuation_score", 4.0);
        weak.put("growth_score", 4.0);
        assertThat(ChinaFundamentalsTool.investmentAdvice(weak)).contains("回避");
    }

    @Test
    void stripRealtimeSnapshotFieldsDropsMarkedLinesAndCompressesBlanks() {
        String text = String.join("\n",
                "# 中国A股基本面分析报告 - 600519",
                "",
                "- **股票代码**: 600519",
                "- **当前股价**: 1481.06",
                "- **涨跌幅**: -0.65%",
                "- **成交量**: 12345",
                "",
                "",
                "- **净资产收益率(ROE)**: 31.2%",
                "",
                "- **总市值**: 18603.5亿",
                "- **毛利率**: 91.5%");
        String out = ChinaFundamentalsTool.stripRealtimeSnapshotFields(text);
        assertThat(out)
                .contains("- **股票代码**: 600519")
                .contains("- **净资产收益率(ROE)**: 31.2%")
                .contains("- **毛利率**: 91.5%")
                .doesNotContain("当前股价")
                .doesNotContain("涨跌幅")
                .doesNotContain("成交量")
                .doesNotContain("总市值");
        // 连续空行压缩为单空行
        assertThat(out).doesNotContain("\n\n\n");
        // 整体去首尾空白
        assertThat(out.startsWith("#")).isTrue();
    }

    @Test
    void reportStripsValuationSnapshotLinesButKeepsMargins() {
        ChinaFundamentalsTool tool = new ChinaFundamentalsTool(null, null);
        Metrics m = new Metrics();
        m.put("pe", "N/A");
        m.put("pe_ttm", "25.3倍");
        m.put("pb", "8.50倍");
        m.put("ps", "N/A");
        m.put("dividend_yield", "N/A");
        m.put("roe", "31.2%");
        m.put("roa", "N/A");
        m.put("gross_margin", "91.54%");
        m.put("net_margin", "52.18%");
        m.put("debt_ratio", "N/A");
        m.put("current_ratio", "N/A");
        m.put("quick_ratio", "N/A");
        m.put("cash_ratio", "N/A");
        m.put("fundamental_score", 8.5);
        m.put("valuation_score", 4.5);
        m.put("growth_score", 6.0);
        m.put("risk_level", "中等");

        String raw = tool.generateFundamentalsReport("600519", null);
        // fd=null → 全部指标 N/A；原始报告含估值快照段（未剥前）
        assertThat(raw).contains("**市盈率TTM(PE_TTM)**: N/A").contains("**净资产收益率(ROE)**: N/A");

        String stripped = ChinaFundamentalsTool.stripRealtimeSnapshotFields(raw);
        assertThat(stripped)
                // 实时/快照字段被剥离
                .doesNotContain("市盈率TTM")
                .doesNotContain("市净率(PB)")
                .doesNotContain("当前股价")
                .doesNotContain("涨跌幅")
                .doesNotContain("成交量")
                .doesNotContain("**总市值**")
                // 财务健康度与盈利能力保留
                .contains("**净资产收益率(ROE)**: N/A")
                .contains("**毛利率**: N/A")
                .contains("**净利率**: N/A")
                .contains("**资产负债率**: N/A")
                // 标题、分析段与投资建议保留
                .contains("# 中国A股基本面分析报告 - 600519")
                .contains("## 🎯 投资价值评估")
                .contains("**基本面评分**: 5.0/10")
                .contains("**风险等级**: 中等");
    }

    @Test
    void marketBoardFollowsPrefixMap() {
        assertThat(ChinaFundamentalsTool.marketBoardOf("600519")).isEqualTo("主板");
        assertThat(ChinaFundamentalsTool.marketBoardOf("300750")).isEqualTo("创业板");
        assertThat(ChinaFundamentalsTool.marketBoardOf("688981")).isEqualTo("科创板");
        assertThat(ChinaFundamentalsTool.marketBoardOf("002594")).isEqualTo("主板");
    }

    @Test
    void specialStocksGetCnAnalysisText() {
        assertThat(ChinaFundamentalsTool.analyzeIndustry("600036", "银行", "主板"))
                .isEqualTo("招商银行是中国优质的股份制银行，零售银行业务和财富管理业务领先。");
        assertThat(ChinaFundamentalsTool.analyzeIndustry("601318", "保险", "主板"))
                .isEqualTo("该股票属于保险行业，在主板上市交易。");
    }

    /** 全字段快照：盈利股形态 */
    private static FundamentalData fullData() {
        FundamentalData fd = new FundamentalData();
        fd.code = "600519";
        fd.name = "贵州茅台";
        fd.industry = "白酒Ⅱ";
        fd.totalMarketCapYi = new BigDecimal("19276.26");
        fd.operatingRevenueYi = new BigDecimal("1332.84");
        fd.peStatic = new BigDecimal("23.42");
        fd.peTtm = new BigDecimal("23.46");
        fd.pb = new BigDecimal("8.06");
        fd.roe = new BigDecimal("24.47");
        fd.roa = new BigDecimal("21.4476392899");
        fd.grossMargin = new BigDecimal("89.581093798");
        fd.netMargin = new BigDecimal("50.9404935478");
        fd.debtToAsset = new BigDecimal("11.9015685357");
        fd.currentRatio = new BigDecimal("7.186652766903");
        fd.quickRatio = new BigDecimal("5.550459004164");
        fd.cashRatio = new BigDecimal("2.240347601531");
        return fd;
    }

    private static String report(FundamentalData fd) {
        return new ChinaFundamentalsTool(null, null).generateFundamentalsReport("600519", fd);
    }

    @Test
    void reportFillsEveryFinancialIndicator() {
        assertThat(report(fullData()))
                .contains("- **总市值**: 19276.26亿元")
                .contains("- **市盈率(PE)**: 23.4倍")
                .contains("- **市盈率TTM(PE_TTM)**: 23.5倍")
                .contains("- **市净率(PB)**: 8.06倍")
                // 单期市销率 = 总市值 / 最新报告期营业收入 = 19276.26 / 1332.84
                .contains("- **市销率(PS)**: 14.46倍")
                .contains("- **净资产收益率(ROE)**: 24.5%")
                .contains("- **总资产收益率(ROA)**: 21.4%")
                .contains("- **毛利率**: 89.6%")
                .contains("- **净利率**: 50.9%")
                .contains("- **资产负债率**: 11.9%")
                .contains("- **流动比率**: 7.19")
                .contains("- **速动比率**: 5.55")
                .contains("- **现金比率**: 2.24")
                // 估值吸引力 5 + PE 23.4(+1.0) + PB 8.06(-0.5)；风险等级按负债率判定
                .contains("**估值吸引力**: 5.5/10")
                .contains("**风险等级**: 较低");
    }

    @Test
    void scoresUseFilledPeAndDebtRatio() {
        FundamentalData cheap = fullData();
        cheap.peStatic = new BigDecimal("12.0");     // <15 → +2.0
        cheap.pb = new BigDecimal("1.20");           // <1.5 → +1.0
        cheap.debtToAsset = new BigDecimal("75.0");  // >70 → 较高
        assertThat(report(cheap))
                .contains("**估值吸引力**: 8.0/10")
                .contains("**风险等级**: 较高");

        // 亏损股：PE 非正无效，估值评分只看 PB；负债率缺失时风险等级走行业规则
        FundamentalData loss = fullData();
        loss.peStatic = new BigDecimal("-11.83");
        loss.peTtm = new BigDecimal("-9.56");
        loss.debtToAsset = null;
        assertThat(report(loss))
                .contains("**市盈率(PE)**: N/A")
                .contains("**市盈率TTM(PE_TTM)**: N/A")
                .contains("**估值吸引力**: 4.5/10")
                .contains("**风险等级**: 中等");
    }

    @Test
    void missingIndicatorsStayNotAvailable() {
        // 金融类公司形态：没有流动/速动/现金比率
        FundamentalData bank = fullData();
        bank.roa = null;
        bank.currentRatio = null;
        bank.quickRatio = null;
        bank.cashRatio = null;
        assertThat(report(bank))
                .contains("**总资产收益率(ROA)**: N/A")
                .contains("**流动比率**: N/A")
                .contains("**速动比率**: N/A")
                .contains("**现金比率**: N/A")
                .contains("**资产负债率**: 11.9%")
                .contains("**股息收益率**: N/A");
    }

    @Test
    void psFallsBackWhenRevenueOrMarketCapMissing() {
        FundamentalData noRevenue = fullData();
        noRevenue.operatingRevenueYi = null;
        assertThat(report(noRevenue)).contains("- **市销率(PS)**: N/A\n");

        FundamentalData noMarketCap = fullData();
        noMarketCap.totalMarketCapYi = null;
        assertThat(report(noMarketCap)).contains("- **市销率(PS)**: N/A（无总股本数据）\n");
    }

    @Test
    void strippedReportKeepsFilledRatiosAndDropsValuationLines() {
        assertThat(ChinaFundamentalsTool.stripRealtimeSnapshotFields(report(fullData())))
                .contains("**总资产收益率(ROA)**: 21.4%")
                .contains("**资产负债率**: 11.9%")
                .contains("**流动比率**: 7.19")
                .contains("**速动比率**: 5.55")
                .contains("**现金比率**: 2.24")
                .doesNotContain("市盈率(PE)")
                .doesNotContain("市盈率TTM(PE_TTM)")
                .doesNotContain("市净率(PB)")
                .doesNotContain("市销率(PS)")
                .doesNotContain("股息收益率")
                .doesNotContain("**总市值**");
    }
}
