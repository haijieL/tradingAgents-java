package com.tradingagents.tools.fundamentals;

import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyFundamentalProvider;
import com.tradingagents.data.provider.EastmoneyFundamentalProvider.FundamentalData;
import com.tradingagents.data.repository.StockInfoRepository;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import com.tradingagents.tools.support.TradingDays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/**
 * A股基本面工具：公司概况 + 口径说明 + 财务报告 + 历史估值分位占位。
 * 财务指标取自东财估值快照与最新报告期主要指标，缺失输出 N/A；实时估值快照类行在工具出口剥离。
 */
@Component
@ToolCatalog(category = "fundamentals", dataSource = DataSourceHandling.SELF_CONTAINED, timeout = TimeoutTier.NORMAL)
public class ChinaFundamentalsTool {

    private static final Logger log = LoggerFactory.getLogger(ChinaFundamentalsTool.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter REPORT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter REPORT_DATE_CN = DateTimeFormatter.ofPattern("yyyy年MM月dd日");
    private static final Locale LC = Locale.US;

    /** 实时估值快照行的剥离标记 */
    private static final String[] DROPPED_MARKERS = {
            "当前价格", "当前股价", "最新价格", "涨跌幅", "成交量", "总市值", "流通市值",
            "基本价格信息", "市盈率(PE)", "市盈率TTM(PE_TTM)", "市净率(PB)", "市销率(PS)", "股息收益率",
    };

    /** 代码前缀 → 市场板块/交易所/类型备用映射 */
    private static final Map<String, String[]> PREFIX_MARKET = Map.ofEntries(
            Map.entry("000", new String[]{"主板", "深圳证券交易所", "综合"}),
            Map.entry("001", new String[]{"主板", "深圳证券交易所", "综合"}),
            Map.entry("002", new String[]{"主板", "深圳证券交易所", "成长型"}),
            Map.entry("003", new String[]{"创业板", "深圳证券交易所", "创新型"}),
            Map.entry("300", new String[]{"创业板", "深圳证券交易所", "高科技"}),
            Map.entry("600", new String[]{"主板", "上海证券交易所", "大盘蓝筹"}),
            Map.entry("601", new String[]{"主板", "上海证券交易所", "大盘蓝筹"}),
            Map.entry("603", new String[]{"主板", "上海证券交易所", "中小盘"}),
            Map.entry("688", new String[]{"科创板", "上海证券交易所", "科技创新"}));

    private final EastmoneyFundamentalProvider fundamentalProvider;
    private final StockInfoRepository stockRepo;

    public ChinaFundamentalsTool(EastmoneyFundamentalProvider fundamentalProvider,
                                 StockInfoRepository stockRepo) {
        this.fundamentalProvider = fundamentalProvider;
        this.stockRepo = stockRepo;
    }

    @Tool(description = "获取A股公司完整基本面数据：营收、净利润、ROE、ROIC、毛利率、净利率、资产负债率、每股收益等核心财务指标。"
            + "面向历史财务、历史估值区间和已披露经营数据分析，不提供当前股价、涨跌幅、成交量等实时快照字段")
    public String getStockFundamentalsUnified(
            @ToolParam(description = "股票代码（A股6位数字，如 600519；也兼容 600519.SH 等带后缀写法）") String ticker,
            @ToolParam(required = false, description = "开始日期，格式 YYYY-MM-DD（可选，基本面分析只需最近数据）") String startDate,
            @ToolParam(required = false, description = "结束日期，格式 YYYY-MM-DD（可选，默认当前日期）") String endDate,
            @ToolParam(required = false, description = "当前日期，格式 YYYY-MM-DD（可选）") String currDate) {

        log.info("[统一基本面工具] 分析股票: {}", ticker);
        try {
            String normalized = ticker == null ? "" : ticker.trim().replaceAll("\\.(SZ|SH|BJ|sz|sh|bj)$", "");
            String now = LocalDate.now().format(DATE);
            if (currDate == null || currDate.isBlank()) {
                currDate = now;
            }

            List<String> sections = new ArrayList<>();

            // 公司概况：本地 StockInfo 优先，缺失字段以东财快照补齐
            EastmoneyFundamentalProvider.FundamentalData fd =
                    fundamentalProvider.fetchFundamentalData(EastmoneyDataProvider.toSecid(normalized));
            String profile = buildCompanyProfile(normalized, fd);
            if (!profile.isEmpty()) {
                sections.add("## A股公司基础信息\n" + profile);
            }

            sections.add("## A股基本面分析口径说明\n"
                    + "- 本工具面向历史财务、历史估值区间和已披露经营数据分析。\n"
                    + "- 不提供当前股价、涨跌幅、成交量、当前总市值等实时快照字段，也不应将这些字段作为基本面结论依据。");
            sections.add("## A股估值快照日期说明\n"
                    + "- 估值快照口径: PE、PE(TTM)、PB、PS(TTM) 等估值指标如被表述为“当前值”，均指对应指标最近可得且有效的交易日快照，而非实时盘口价格。\n"
                    + "- 历史估值分位部分如已在指标后附带日期，该日期就是该指标本次采用的估值快照日期；若不同指标日期不同，不默认视为同一交易日。");

            LocalDate stable = TradingDays.applyStableDataCutoff(LocalDate.parse(normalize(currDate)),
                    LocalDate.now(), LocalDateTime.now().getHour());
            String stableNote = TradingDays.stableCutoffNote(currDate, stable.format(DATE));
            if (!stableNote.isEmpty()) {
                sections.add("## A股数据日期说明\n- " + stableNote);
            }

            try {
                String report = generateFundamentalsReport(normalized, fd);
                report = stripRealtimeSnapshotFields(report);
                sections.add("## A股基本面财务数据\n" + report);
            } catch (Exception e) {
                log.error("[统一基本面工具] A股基本面数据获取失败", e);
                sections.add("## A股基本面财务数据\n获取失败: " + e.getMessage());
            }

            sections.add("## A股历史估值分位\n工具结果未提供历史估值分位数据。");

            String combined = "# " + ticker + " 基本面分析数据\n\n"
                    + "**股票类型**: 中国A股\n"
                    + "**货币**: 人民币 (¥)\n"
                    + "**分析日期**: " + currDate + "\n\n"
                    + String.join("\n", sections) + "\n\n"
                    + "---\n"
                    + "*数据来源: 根据股票类型自动选择最适合的数据源*\n";
            log.info("[统一基本面工具] 数据获取完成，总长度: {}", combined.length());
            return combined;
        } catch (Exception e) {
            log.error("[统一基本面工具] 执行失败", e);
            return "统一基本面分析工具执行失败: " + e.getMessage();
        }
    }

    /** 6 行基础信息，缺失字段用缺省文案 */
    private String buildCompanyProfile(String ticker, EastmoneyFundamentalProvider.FundamentalData fd) {
        var stockInfo = stockRepo.findById(ticker).orElse(null);
        String name = firstNonBlank(stockInfo == null ? null : stockInfo.getName(),
                fd == null ? null : fd.name, "未知公司");
        String industry = firstNonBlank(stockInfo == null ? null : stockInfo.getIndustry(),
                fd == null ? null : fd.industry, "未知");
        String market = stockInfo != null && stockInfo.getMarket() != null ? stockInfo.getMarket() : "";
        if (market.isBlank()) {
            market = marketBoardOf(ticker);
        } else {
            market = market.equals("SH") ? "主板" : market.equals("SZ") ? marketBoardOf(ticker) : market;
        }
        return "股票代码: " + ticker + "\n"
                + "股票名称: " + name + "\n"
                + "所属地区: 未知\n"
                + "所属行业: " + industry + "\n"
                + "上市市场: " + market + "\n"
                + "上市日期: 未知";
    }

    /**
     * standard 模板财务报告 + 评分与分析分支，
     * 财务指标源=东财估值快照 + 最新报告期主要指标，缺失输出 N/A。
     */
    String generateFundamentalsReport(String symbol, EastmoneyFundamentalProvider.FundamentalData fd) {
        String company = firstNonBlank(fd == null ? null : fd.name, null, "未知公司");
        String industry = firstNonBlank(fd == null ? null : fd.industry, null, "未知");
        String market = marketBoardOf(symbol);

        Metrics m = new Metrics();
        m.put("pe", pe1(fd == null ? null : fd.peStatic));
        m.put("pe_ttm", pe1(fd == null ? null : fd.peTtm));
        m.put("pb", fd != null && fd.pb != null ? String.format(LC, "%.2f倍", fd.pb) : "N/A");
        m.put("ps", psOf(fd));
        m.put("dividend_yield", "N/A");
        m.put("roe", pct1(fd == null ? null : fd.roe));
        m.put("roa", pct1(fd == null ? null : fd.roa));
        m.put("gross_margin", pct1(fd == null ? null : fd.grossMargin));
        m.put("net_margin", pct1(fd == null ? null : fd.netMargin));
        m.put("debt_ratio", pct1(fd == null ? null : fd.debtToAsset));
        m.put("current_ratio", ratio2(fd == null ? null : fd.currentRatio));
        m.put("quick_ratio", ratio2(fd == null ? null : fd.quickRatio));
        m.put("cash_ratio", ratio2(fd == null ? null : fd.cashRatio));

        m.put("fundamental_score", calcFundamentalScore(m));
        m.put("valuation_score", calcValuationScore(m));
        m.put("growth_score", calcGrowthScore(industry));
        m.put("risk_level", calcRiskLevel(m, industry));

        String dataNote = "\n✅ **数据说明**: 财务指标基于真实财务数据计算";
        String analysisDate = LocalDateTime.now().format(REPORT_DATE_CN);
        String totalMarketCap = fd != null && fd.totalMarketCapYi != null
                ? String.format(LC, "%.2f亿元", fd.totalMarketCapYi) : "N/A";

        return "# 中国A股基本面分析报告 - " + symbol + "\n\n"
                + "## 📊 股票基本信息\n"
                + "- **股票代码**: " + symbol + "\n"
                + "- **股票名称**: " + company + "\n"
                + "- **所属行业**: " + industry + "\n"
                + "- **市场板块**: " + market + "\n"
                + "- **当前股价**: N/A\n"
                + "- **涨跌幅**: N/A\n"
                + "- **成交量**: N/A\n"
                + "- **分析日期**: " + analysisDate + dataNote + "\n\n"
                + "## 💰 财务数据分析\n\n"
                + "### 估值指标\n"
                + "- **总市值**: " + totalMarketCap + "\n"
                + "- **市盈率(PE)**: " + m.get("pe") + "\n"
                + "- **市盈率TTM(PE_TTM)**: " + m.get("pe_ttm") + "\n"
                + "- **市净率(PB)**: " + m.get("pb") + "\n"
                + "- **市销率(PS)**: " + m.get("ps") + "\n"
                + "- **股息收益率**: " + m.get("dividend_yield") + "\n\n"
                + "### 盈利能力指标\n"
                + "- **净资产收益率(ROE)**: " + m.get("roe") + "\n"
                + "- **总资产收益率(ROA)**: " + m.get("roa") + "\n"
                + "- **毛利率**: " + m.get("gross_margin") + "\n"
                + "- **净利率**: " + m.get("net_margin") + "\n\n"
                + "### 财务健康度\n"
                + "- **资产负债率**: " + m.get("debt_ratio") + "\n"
                + "- **流动比率**: " + m.get("current_ratio") + "\n"
                + "- **速动比率**: " + m.get("quick_ratio") + "\n"
                + "- **现金比率**: " + m.get("cash_ratio") + "\n\n"
                + "## 📈 行业分析\n"
                + analyzeIndustry(symbol, industry, market) + "\n\n"
                + "## 🎯 投资价值评估\n"
                + "### 估值水平分析\n" + analyzeValuation(m) + "\n\n"
                + "### 成长性分析\n" + analyzeGrowth(symbol) + "\n\n"
                + "## 💡 投资建议\n"
                + "- **基本面评分**: " + m.get("fundamental_score") + "/10\n"
                + "- **估值吸引力**: " + m.get("valuation_score") + "/10\n"
                + "- **成长潜力**: " + m.get("growth_score") + "/10\n"
                + "- **风险等级**: " + m.get("risk_level") + "\n\n"
                + investmentAdvice(m) + "\n\n"
                + "---\n"
                + "**重要声明**: 本报告基于公开数据和模型估算生成，仅供参考，不构成投资建议。\n"
                + "**数据来源**: 东方财富数据接口\n"
                + "**生成时间**: " + LocalDateTime.now().format(REPORT_TIME) + "\n";
    }

    // ===== 指标格式 =====

    /** 百分比保留 1 位小数，缺失为 N/A */
    private static String pct1(BigDecimal value) {
        return value == null ? "N/A" : String.format(LC, "%.1f%%", value);
    }

    /** 比率保留 2 位小数，缺失为 N/A */
    private static String ratio2(BigDecimal value) {
        return value == null ? "N/A" : String.format(LC, "%.2f", value);
    }

    /** 市盈率仅正值有效（亏损股为 N/A），保留 1 位小数 */
    private static String pe1(BigDecimal value) {
        return value == null || value.signum() <= 0 ? "N/A" : String.format(LC, "%.1f倍", value);
    }

    /** 市销率 = 总市值 / 最新报告期营业收入（单期口径）；无营收为 N/A，有营收无市值为 N/A（无总股本数据） */
    private static String psOf(FundamentalData fd) {
        BigDecimal revenue = fd == null ? null : fd.operatingRevenueYi;
        BigDecimal marketCap = fd == null ? null : fd.totalMarketCapYi;
        if (revenue == null || revenue.signum() <= 0) {
            return "N/A";
        }
        if (marketCap == null || marketCap.signum() <= 0) {
            return "N/A（无总股本数据）";
        }
        return String.format(LC, "%.2f倍", marketCap.divide(revenue, MathContext.DECIMAL64));
    }

    // ===== 评分 =====

    static double calcFundamentalScore(Metrics m) {
        double score = 5.0;
        String roe = m.get("roe");
        if (!"N/A".equals(roe)) {
            try {
                double v = Double.parseDouble(roe.replace("%", ""));
                if (v > 15) score += 1.5;
                else if (v > 10) score += 1.0;
                else if (v > 5) score += 0.5;
            } catch (Exception ignored) {
            }
        }
        String netMargin = m.get("net_margin");
        if (!"N/A".equals(netMargin)) {
            try {
                double v = Double.parseDouble(netMargin.replace("%", ""));
                if (v > 20) score += 1.0;
                else if (v > 10) score += 0.5;
            } catch (Exception ignored) {
            }
        }
        return Math.min(score, 10.0);
    }

    static double calcValuationScore(Metrics m) {
        double score = 5.0;
        String pe = m.get("pe");
        if (!"N/A".equals(pe) && !pe.contains("亏损")) {
            try {
                double v = Double.parseDouble(pe.replace("倍", ""));
                if (v < 15) score += 2.0;
                else if (v < 25) score += 1.0;
                else if (v > 50) score -= 1.0;
            } catch (Exception ignored) {
            }
        }
        String pb = m.get("pb");
        if (!"N/A".equals(pb)) {
            try {
                double v = Double.parseDouble(pb.replace("倍", ""));
                if (v < 1.5) score += 1.0;
                else if (v < 3) score += 0.5;
                else if (v > 5) score -= 0.5;
            } catch (Exception ignored) {
            }
        }
        return Math.min(Math.max(score, 1.0), 10.0);
    }

    static double calcGrowthScore(String industry) {
        double score = 6.0;
        if (industry.contains("科技") || industry.contains("软件") || industry.contains("互联网")) {
            score += 1.0;
        } else if (industry.contains("银行") || industry.contains("保险")) {
            score -= 0.5;
        }
        return Math.min(Math.max(score, 1.0), 10.0);
    }

    static String calcRiskLevel(Metrics m, String industry) {
        String debtRatio = m.get("debt_ratio");
        if (!"N/A".equals(debtRatio)) {
            try {
                double v = Double.parseDouble(debtRatio.replace("%", ""));
                if (v > 70) return "较高";
                if (v > 50) return "中等";
                return "较低";
            } catch (Exception ignored) {
            }
        }
        if (industry.contains("银行")) return "中等";
        if (industry.contains("科技") || industry.contains("创业板")) return "较高";
        return "中等";
    }

    // ===== 分析文案 =====

    static String analyzeValuation(Metrics m) {
        double score = Double.parseDouble(m.get("valuation_score"));
        if (score >= 8) {
            return "当前估值水平较为合理，具有一定的投资价值。市盈率和市净率相对较低，安全边际较高。";
        }
        if (score >= 6) {
            return "估值水平适中，需要结合基本面和成长性综合判断投资价值。";
        }
        return "当前估值偏高，投资需谨慎。建议等待更好的买入时机。";
    }

    static String analyzeGrowth(String symbol) {
        if (symbol.startsWith("000001") || symbol.startsWith("600036")) {
            return "银行业整体增长稳定，受益于经济发展和金融深化。数字化转型和财富管理业务是主要增长点。";
        }
        if (symbol.startsWith("300")) {
            return "创业板公司通常具有较高的成长潜力，但也伴随着较高的风险。需要关注技术创新和市场拓展能力。";
        }
        return "成长潜力需要结合具体行业和公司基本面分析。建议关注行业发展趋势和公司竞争优势。";
    }

    static String analyzeIndustry(String symbol, String industry, String market) {
        return switch (symbol) {
            case "000001" -> "平安银行是中国领先的股份制商业银行，在零售银行业务方面具有显著优势。";
            case "600036" -> "招商银行是中国优质的股份制银行，零售银行业务和财富管理业务领先。";
            case "000002" -> "万科A是中国房地产行业龙头企业，在住宅开发领域具有领先地位。";
            case "002475" -> "立讯精密是全球领先的精密制造服务商，主要从事连接器、声学、无线充电等产品的研发制造。";
            default -> "该股票属于" + industry + "行业，在" + market + "上市交易。";
        };
    }

    static String investmentAdvice(Metrics m) {
        double total = (Double.parseDouble(m.get("fundamental_score"))
                + Double.parseDouble(m.get("valuation_score"))
                + Double.parseDouble(m.get("growth_score"))) / 3;
        if (total >= 7.5) {
            return "**投资建议**: 🟢 **买入**\n- 基本面良好，估值合理，具有较好的投资价值\n"
                    + "- 建议分批建仓，长期持有\n- 适合价值投资者和稳健型投资者";
        }
        if (total >= 6.0) {
            return "**投资建议**: 🟡 **观望**\n- 基本面一般，需要进一步观察\n"
                    + "- 可以小仓位试探，等待更好时机\n- 适合有经验的投资者";
        }
        return "**投资建议**: 🔴 **回避**\n- 当前风险较高，不建议投资\n"
                + "- 建议等待基本面改善或估值回落\n- 风险承受能力较低的投资者应避免";
    }

    /**
     * 删除含任一实时标记的行、压缩连续空行、整体去首尾空白。
     */
    static String stripRealtimeSnapshotFields(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        List<String> cleaned = new ArrayList<>();
        boolean previousBlank = false;
        for (String rawLine : text.split("\n", -1)) {
            String line = rawLine.replaceAll("\\s+$", "");
            String stripped = line.trim();
            if (!stripped.isEmpty() && containsAny(stripped)) {
                continue;
            }
            if (stripped.isEmpty()) {
                if (previousBlank) {
                    continue;
                }
                previousBlank = true;
                cleaned.add("");
                continue;
            }
            previousBlank = false;
            cleaned.add(line);
        }
        return String.join("\n", cleaned).trim();
    }

    private static boolean containsAny(String line) {
        for (String marker : DROPPED_MARKERS) {
            if (line.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static String firstNonBlank(String a, String b, String fallback) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return fallback;
    }

    /** 板块备用映射名 */
    static String marketBoardOf(String symbol) {
        String[] entry = PREFIX_MARKET.get(symbol.substring(0, Math.min(3, symbol.length())));
        return entry == null ? "未知市场" : entry[0];
    }

    private static String normalize(String date) {
        String digits = date.replaceAll("[^0-9]", "");
        return digits.length() >= 8
                ? digits.substring(0, 4) + "-" + digits.substring(4, 6) + "-" + digits.substring(6, 8)
                : date;
    }

    /** 指标字典（值均为已格式化字符串） */
    static final class Metrics {
        private final Map<String, String> values = new java.util.LinkedHashMap<>();

        void put(String key, Object value) {
            values.put(key, String.valueOf(value));
        }

        String get(String key) {
            return values.get(key);
        }
    }
}
