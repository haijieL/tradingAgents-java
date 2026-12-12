package com.tradingagents.tools.fundamentals;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyEtfProvider;
import com.tradingagents.tools.registry.DataSourceHandling;
import com.tradingagents.tools.registry.TimeoutTier;
import com.tradingagents.tools.registry.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ETF 基本面工具。数据源：行情=东财 ulist 快照、净值/申赎状态=f10 lsjz、
 * 概况=jbgk 页面解析、近期走势=东财 K 线（最新 5 条按时间升序展示）。
 */
@Component
@ToolCatalog(category = "fundamentals", dataSource = DataSourceHandling.PARTIAL, timeout = TimeoutTier.NORMAL)
public class EtfFundamentalsTool {

    private static final Logger log = LoggerFactory.getLogger(EtfFundamentalsTool.class);

    private final EastmoneyEtfProvider etfProvider;
    private final EastmoneyDataProvider eastmoneyProvider;

    public EtfFundamentalsTool(EastmoneyEtfProvider etfProvider,
                               EastmoneyDataProvider eastmoneyProvider) {
        this.etfProvider = etfProvider;
        this.eastmoneyProvider = eastmoneyProvider;
    }

    @Tool(description = "获取 ETF 的净值、规模、费率、折溢价、申赎状态、跟踪指数、涨跌幅等。")
    public String getEtfFundamentals(
            @ToolParam(description = "ETF 代码（如 510050、159919）") String ticker,
            @ToolParam(required = false, description = "开始日期 YYYY-MM-DD（当前未使用）") String startDate,
            @ToolParam(required = false, description = "结束日期 YYYY-MM-DD（当前未使用）") String endDate,
            @ToolParam(required = false, description = "当前日期 YYYY-MM-DD") String currDate) {
        log.info("ETF 基本面分析: ticker={}", ticker);
        String code = normalizeEtfSymbol(ticker);
        if (code == null || code.length() != 6) {
            return "❌ 无效的 ETF 代码: " + ticker + "，请输入 6 位数字（如 510050、159919）";
        }
        if (!(code.startsWith("50") || code.startsWith("51") || code.startsWith("52")
                || code.startsWith("15") || code.startsWith("16"))) {
            return "❌ " + ticker + " 不是 ETF 代码。ETF 代码通常为 50/51/52 开头（沪市）或 15/16 开头（深市）";
        }
        try {
            var quote = etfProvider.quote(code);
            var navs = etfProvider.navRows(code, 5);
            Map<String, String> overview = etfProvider.overview(code);

            Map<String, String> spot = new LinkedHashMap<>();
            if (quote != null) {
                spot.put("name", quote.name());
                spot.put("code", quote.code());
                spot.put("fullSymbol", fullSymbol(code));
                spot.put("latestPrice", quote.price());
                spot.put("changePct", quote.changePct());
                spot.put("volume", quote.volumeHand());
                spot.put("amount", quote.amountYuan());
            }
            overview.forEach((key, value) -> spot.putIfAbsent(key, value));
            if (!navs.isEmpty()) {
                var latest = navs.get(0);
                spot.putIfAbsent("unitNav", latest.unitNav());
                spot.putIfAbsent("accumNav", latest.accumNav());
                spot.putIfAbsent("navGrowthRate", latest.growthRate());
                spot.putIfAbsent("latestNavDate", latest.date());
                spot.putIfAbsent("purchaseStatus", latest.purchaseStatus());
                spot.putIfAbsent("redemptionStatus", latest.redemptionStatus());
            }
            if (quote != null && spot.get("unitNav") != null) {
                spot.putIfAbsent("marketPrice", quote.price());
                try {
                    double price = Double.parseDouble(quote.price());
                    double nav = Double.parseDouble(spot.get("unitNav"));
                    if (nav != 0) {
                        spot.put("premiumDiscountRate", String.format(java.util.Locale.US, "%.4f",
                                (price / nav - 1) * 100));
                    }
                } catch (NumberFormatException ignore) {
                }
            }

            String analysisDate = currDate == null || currDate.isBlank()
                    ? LocalDate.now().toString() : currDate;
            StringBuilder sb = new StringBuilder();
            sb.append("# ").append(ticker).append(" ETF 基本面分析数据\n");
            sb.append("**分析日期**: ").append(analysisDate).append("\n\n");

            if (!spot.isEmpty()) {
                sb.append("## ETF 基本信息\n");
                sb.append("- 名称: ").append(fmt(spot.get("name"))).append('\n');
                sb.append("- 代码: ").append(fmt(spot.get("code"))).append('\n');
                sb.append("- 完整代码: ").append(fmt(spot.get("fullSymbol"))).append('\n');
                sb.append("- 基金类型: ").append(fmt(spot.get("fundType"))).append('\n');
                sb.append("- 跟踪指数: ").append(fmt(spot.get("trackIndex"))).append('\n');
                sb.append("- 管理人: ").append(fmt(spot.get("management"))).append('\n');
                sb.append("- 托管人: ").append(fmt(spot.get("custodian"))).append('\n');
                sb.append("- 成立日期: ").append(fmt(normalizeDate(spot.get("foundDate")))).append('\n');
                sb.append("- 上市日期: ").append(fmt(normalizeDate(spot.get("listDate")))).append('\n');
                sb.append('\n');
                sb.append("## 当前行情\n");
                sb.append("- 最新价: ").append(fmt(spot.get("latestPrice"), " 元")).append('\n');
                sb.append("- 涨跌幅: ").append(fmt(spot.get("changePct"), "%")).append('\n');
                sb.append("- 成交量: ").append(fmt(spot.get("volume"))).append(" 手\n");
                sb.append("- 成交额: ").append(fmt(spot.get("amount"))).append(" 元\n");
                sb.append("- 规模: ").append(fmt(spot.get("fundScale"))).append(" 份\n");
                sb.append('\n');
                sb.append("## ETF 深属性\n");
                sb.append("- 单位净值: ").append(fmt(spot.get("unitNav"))).append('\n');
                sb.append("- 累计净值: ").append(fmt(spot.get("accumNav"))).append('\n');
                sb.append("- 净值日期: ").append(fmt(normalizeDate(spot.get("latestNavDate")))).append('\n');
                sb.append("- 场内市价: ").append(fmt(spot.get("marketPrice"))).append('\n');
                sb.append("- 折溢价率: ").append(fmt(spot.get("premiumDiscountRate"), "%")).append('\n');
                sb.append("- 净值增长率: ").append(fmt(spot.get("navGrowthRate"), "%")).append('\n');
                sb.append("- 管理费: ").append(fmt(spot.get("managementFee"), "%")).append('\n');
                sb.append("- 托管费: ").append(fmt(spot.get("custodianFee"), "%")).append('\n');
                sb.append("- 起购金额: ").append(fmt(spot.get("minAmount"))).append('\n');
                sb.append("- 申购开始日: ").append(fmt(normalizeDate(spot.get("purchaseStartDate")))).append('\n');
                sb.append("- 赎回开始日: ").append(fmt(normalizeDate(spot.get("redemptionStartDate")))).append('\n');
                sb.append("- 申购状态: ").append(fmt(spot.get("purchaseStatus"))).append('\n');
                sb.append("- 赎回状态: ").append(fmt(spot.get("redemptionStatus"))).append('\n');
                sb.append("- 投资类型: ").append(fmt(spot.get("investType"))).append('\n');
                sb.append("- 基金状态: ").append(fmt(spot.get("status"))).append('\n');
                sb.append("- 跟踪误差: 暂无直接数据源\n");
                sb.append("- 申赎清单结构: 暂无直接数据源\n");
                sb.append('\n');
            } else {
                sb.append("## 当前行情\n⚠️ 未能获取实时数据，请检查网络或数据源。\n\n");
            }

            List<KlineRecord> bars = eastmoneyProvider.fetchKlinesBySecid(
                    EastmoneyEtfProvider.etfSecid(code), 40, 101);
            if (!bars.isEmpty()) {
                sb.append("## 近期走势\n");
                List<KlineRecord> recent = bars.size() >= 5 ? bars.subList(bars.size() - 5, bars.size()) : bars;
                for (KlineRecord bar : recent) {
                    sb.append("- ").append(bar.tradeDate()).append(": 收盘 ")
                            .append(plain(bar.close())).append(", 涨跌幅 ")
                            .append(plain(bar.changePct())).append("%\n");
                }
                sb.append('\n');
            } else {
                sb.append("## 近期走势\n⚠️ 未能获取历史数据。\n\n");
            }

            sb.append("---\n");
            sb.append("*说明: ETF 无 PE/PB/ROE 等个股估值指标，分析时请关注净值、规模、费率、折溢价、申赎状态、跟踪指数等。跟踪误差与申赎清单结构当前暂无直接数据源。*");
            return sb.toString();
        } catch (Exception e) {
            log.error("ETF 基本面分析失败", e);
            return "❌ ETF 基本面分析失败: " + e.getMessage();
        }
    }

    /** 缺失显示 "-"，否则原值 + 后缀 */
    private static String fmt(String value, String suffix) {
        return isMissing(value) ? "-" : value + suffix;
    }

    private static String fmt(String value) {
        return fmt(value, "");
    }

    /** null 或空白、"-"/"--" 等占位视为缺失 */
    private static boolean isMissing(String value) {
        if (value == null) {
            return true;
        }
        String s = value.trim();
        return s.isEmpty() || "-".equals(s) || "--".equals(s) || "None".equals(s)
                || "nan".equals(s) || "NaN".equals(s);
    }

    /** 8 位数字串转 ISO，其余原样 */
    private static String normalizeDate(String value) {
        if (isMissing(value)) {
            return null;
        }
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() == 8) {
            return digits.substring(0, 4) + "-" + digits.substring(4, 6) + "-" + digits.substring(6, 8);
        }
        return value;
    }

    /** 剥交易所前后缀取 6 位数字 */
    static String normalizeEtfSymbol(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return "";
        }
        String s = symbol.trim().toUpperCase();
        for (String prefix : new String[]{"SH", "SZ", "SS"}) {
            if (s.startsWith(prefix)) {
                s = s.substring(prefix.length());
                break;
            }
        }
        for (String suffix : new String[]{".SH", ".SZ", ".SS"}) {
            if (s.endsWith(suffix)) {
                s = s.substring(0, s.length() - suffix.length());
                break;
            }
        }
        String digits = s.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return "";
        }
        return digits.length() <= 6
                ? String.format("%6s", digits).replace(' ', '0')
                : digits.substring(digits.length() - 6);
    }

    /** 50/51/52 沪市、15/16 深市、其余沪市 */
    static String fullSymbol(String code) {
        if (code == null || code.length() != 6) {
            return "";
        }
        if (code.startsWith("50") || code.startsWith("51") || code.startsWith("52")) {
            return code + ".SH";
        }
        if (code.startsWith("15") || code.startsWith("16")) {
            return code + ".SZ";
        }
        return code + ".SH";
    }

    /** 数值原样输出（东财固定小数位文本），去掉可能的尾随零干扰 */
    private static String plain(java.math.BigDecimal value) {
        return value == null ? "-" : value.stripTrailingZeros().toPlainString();
    }
}
