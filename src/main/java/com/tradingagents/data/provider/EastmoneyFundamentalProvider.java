package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 东方财富基本面 Provider (估值 / 财务 / 风险数据)
 *
 * 接口: push2.eastmoney.com/api/qt/stock/get（估值 + 最新报告期财务快照）
 *   f58=名称 f116=总市值(元) f117=流通市值 f127=行业 f162=PE(动) f163=PE(静) f164=PE(TTM) f167=PB
 *   f173=ROE(%) f186=毛利率(%) f187=净利率(%) f188=资产负债率(%) f183=营业收入(元, 最新报告期累计)
 *   亏损股的 PE 以 "-" 下发
 * 接口: datacenter.eastmoney.com RPT_F10_FINANCE_MAINFINADATA（最新报告期主要指标, 按 6 位代码过滤）
 *   ZZCJLL=总资产净利率(%) LD=流动比率 SD=速动比率 XJLLB=现金比率(货币资金/流动负债)
 *   金融类公司没有流动/速动/现金比率，三项为 null
 *
 * 调用点: AnalysisService.prepareState / restoreState
 *   var fd = fundamentalProvider.fetchFundamentalData(secid)   // 返回对象含 public 字段 industry
 *   fundamentalProvider.buildFundamentalContext(fd)            // 复用同一份快照构建上下文
 *   fundamentalProvider.buildRiskContext(fd)
 *   (快照只拉一次, 上下文构建复用 fd, 避免单次分析重复请求东财触发风控)
 */
@Slf4j
@Component
public class EastmoneyFundamentalProvider {

    private static final String SNAPSHOT_URL =
            "https://push2.eastmoney.com/api/qt/stock/get"
                    + "?secid=%s&fields=f57,f58,f116,f117,f127,f162,f163,f164,f167,f168,f183,f184,f185,f186,f187,f188,f173";

    private static final String RATIO_URL =
            "https://datacenter.eastmoney.com/securities/api/data/v1/get?reportName=RPT_F10_FINANCE_MAINFINADATA"
                    + "&columns=REPORT_DATE,ZZCJLL,LD,SD,XJLLB&pageNumber=1&pageSize=1"
                    + "&sortTypes=-1&sortColumns=REPORT_DATE&source=HSF10&client=PC"
                    + "&filter=(SECURITY_CODE%3D%22{code}%22)";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /**
     * 基本面数据载体
     * 注意: 调用方使用字段访问 fd.industry (非方法)，必须为 public 字段
     */
    public static class FundamentalData {
        public String code;
        public String name;
        public String industry;
        public BigDecimal totalMarketCapYi;   // 总市值 (亿元)
        public BigDecimal floatMarketCapYi;   // 流通市值 (亿元)
        public BigDecimal peTtm;              // 市盈率(TTM)
        public BigDecimal peStatic;           // 市盈率(静态)
        public BigDecimal pb;                 // 市净率
        public BigDecimal roe;                // 净资产收益率 (%)
        public BigDecimal roa;                // 总资产净利率 (%)
        public BigDecimal grossMargin;        // 毛利率 (%)
        public BigDecimal netMargin;          // 净利率 (%)
        public BigDecimal debtToAsset;        // 资产负债率 (%)
        public BigDecimal currentRatio;       // 流动比率
        public BigDecimal quickRatio;         // 速动比率
        public BigDecimal cashRatio;          // 现金比率 (货币资金/流动负债)
        public BigDecimal operatingRevenueYi; // 营业收入 (亿元, 最新报告期累计)
    }

    /**
     * 构建基本面上下文文本 (复用调用方已拉取的快照)
     */
    public String buildFundamentalContext(FundamentalData fd) {
        if (fd == null) return null;

        StringBuilder sb = new StringBuilder("=== 基本面数据 ===\n\n");
        sb.append("股票: ").append(fd.name).append("(").append(fd.code).append(")\n");
        sb.append("所属行业: ").append(fd.industry == null || fd.industry.isBlank() ? "未知" : fd.industry).append("\n");
        if (fd.totalMarketCapYi != null) sb.append("总市值: ").append(fd.totalMarketCapYi).append(" 亿元\n");
        if (fd.floatMarketCapYi != null) sb.append("流通市值: ").append(fd.floatMarketCapYi).append(" 亿元\n");
        if (fd.peTtm != null) sb.append("市盈率: ").append(fd.peTtm).append("\n");
        if (fd.pb != null) sb.append("市净率: ").append(fd.pb).append("\n");
        if (fd.roe != null) sb.append("ROE: ").append(fd.roe).append("%\n");
        if (fd.grossMargin != null) sb.append("毛利率: ").append(fd.grossMargin).append("%\n");
        if (fd.netMargin != null) sb.append("净利率: ").append(fd.netMargin).append("%\n");
        return sb.toString();
    }

    /**
     * 拉取原始基本面数据 (供 AnalysisService 取 industry)
     */
    public FundamentalData fetchFundamentalData(String secid) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(SNAPSHOT_URL, secid));
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) return null;

            FundamentalData fd = new FundamentalData();
            fd.code = data.path("f57").asText("");
            fd.name = data.path("f58").asText("");
            fd.industry = readText(data, "f127");
            fd.totalMarketCapYi = readYi(data, "f116");
            fd.floatMarketCapYi = readYi(data, "f117");
            fd.peTtm = readScaled(data, "f164");
            fd.peStatic = readScaled(data, "f163");
            fd.pb = readScaled(data, "f167");
            fd.roe = readDecimal(data, "f173");
            fd.grossMargin = readDecimal(data, "f186");
            fd.netMargin = readDecimal(data, "f187");
            fd.debtToAsset = readDecimal(data, "f188");
            fd.operatingRevenueYi = readYi(data, "f183");
            fillRatios(fd);
            return fd;
        } catch (Exception e) {
            log.warn("fetchFundamentalData failed for {}: ", secid, e);
            return null;
        }
    }

    /** 用最新报告期主要指标补全 ROA 与流动/速动/现金比率；该接口失败不影响已取到的快照字段 */
    private void fillRatios(FundamentalData fd) {
        if (fd.code == null || fd.code.isBlank()) {
            return;
        }
        try {
            JsonNode row = JsonHttpClient.getJson(RATIO_URL.replace("{code}", fd.code))
                    .path("result").path("data").path(0);
            if (row.isMissingNode() || row.isNull()) {
                return;
            }
            fd.roa = readDecimal(row, "ZZCJLL");
            fd.currentRatio = readDecimal(row, "LD");
            fd.quickRatio = readDecimal(row, "SD");
            fd.cashRatio = readDecimal(row, "XJLLB");
        } catch (Exception e) {
            log.warn("fetchMainFinance failed for {}: {}", fd.code, e.getMessage());
        }
    }

    /**
     * 构建风控上下文 (波动率视角的估值风险提示, 复用调用方已拉取的快照)
     */
    public String buildRiskContext(FundamentalData fd) {
        if (fd == null) return null;

        StringBuilder sb = new StringBuilder("=== 风险评估数据 ===\n\n");
        if (fd.peTtm != null) {
            sb.append("估值水位: 市盈率 ").append(fd.peTtm);
            if (fd.peTtm.signum() > 0 && fd.peTtm.doubleValue() > 60) {
                sb.append(" — 偏高，需警惕估值回落风险");
            } else if (fd.peTtm.signum() > 0 && fd.peTtm.doubleValue() < 15) {
                sb.append(" — 处于低位，估值风险相对可控");
            }
            sb.append("\n");
        }
        if (fd.pb != null) {
            sb.append("市净率: ").append(fd.pb)
                    .append(fd.pb.doubleValue() > 8 ? " — 破净风险低但存在高溢价" : "").append("\n");
        }
        if (fd.totalMarketCapYi != null) {
            sb.append("市值规模: ").append(fd.totalMarketCapYi).append(" 亿元");
            if (fd.totalMarketCapYi.doubleValue() < 50) {
                sb.append(" — 小盘股，波动与流动性风险较高");
            }
            sb.append("\n");
        }
        sb.append("提示: 以上为静态估值快照，请结合K线波动率与大盘情绪综合评估\n");
        return sb.toString();
    }

    // ===== 解析工具 =====

    private static String readText(JsonNode data, String field) {
        String v = data.path(field).asText(null);
        return (v == null || v.isBlank() || "-".equals(v)) ? "" : v;
    }

    private static BigDecimal readDecimal(JsonNode data, String field) {
        JsonNode node = data.path(field);
        if (node.isMissingNode() || node.isNull()) return null;
        String s = node.asText();
        if (s.isBlank() || "-".equals(s)) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 接口以 ×100 整数下发的字段 → 真实值 */
    private static BigDecimal readScaled(JsonNode data, String field) {
        BigDecimal v = readDecimal(data, field);
        if (v == null) return null;
        return v.divide(HUNDRED, 4, RoundingMode.HALF_UP);
    }

    /** 元 → 亿元 */
    private static BigDecimal readYi(JsonNode data, String field) {
        BigDecimal v = readDecimal(data, field);
        if (v == null) return null;
        return v.divide(BigDecimal.valueOf(1_0000_0000L), 2, RoundingMode.HALF_UP);
    }
}
