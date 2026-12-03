package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 东方财富基本面 Provider (估值 / 财务 / 风险数据)
 *
 * 接口: push2.eastmoney.com/api/qt/stock/get
 *   f58=名称 f116=总市值(元) f117=流通市值 f162=PE(动) f167=PB f127=行业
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
        public BigDecimal peTtm;              // 市盈率
        public BigDecimal pb;                 // 市净率
        public BigDecimal roe;                // 净资产收益率 (%)
        public BigDecimal grossMargin;        // 毛利率 (%)
        public BigDecimal netMargin;          // 净利率 (%)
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
            fd.peTtm = Objects.requireNonNull(readDecimal(data, "f162")).divide(new BigDecimal(100));
            fd.pb = Objects.requireNonNull(readDecimal(data, "f167")).divide(new BigDecimal(100));
            fd.roe = readDecimal(data, "f173");
            fd.grossMargin = readDecimal(data, "f186");
            fd.netMargin = readDecimal(data, "f187");
            return fd;
        } catch (Exception e) {
            log.warn("fetchFundamentalData failed for {}: ", secid, e);
            return null;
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

    /** 元 → 亿元 */
    private static BigDecimal readYi(JsonNode data, String field) {
        BigDecimal v = readDecimal(data, field);
        if (v == null) return null;
        return v.divide(BigDecimal.valueOf(1_0000_0000L), 2, RoundingMode.HALF_UP);
    }
}
