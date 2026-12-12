package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 东方财富指数快照 Provider（大盘族工具的数据源）
 *
 * 接口: push2.eastmoney.com/api/qt/stock/get（指数 secid 如 1.000001 / 1.000300）
 *   f43=最新价×100 f60=昨收×100 f170=涨跌幅×100 f168=换手率×100 f116=总市值(元) f6=成交额(元)
 */
@Slf4j
@Component
public class EastmoneyIndexSnapshotProvider {

    private static final String SNAPSHOT_URL =
            "https://push2.eastmoney.com/api/qt/stock/get"
                    + "?secid=%s&fields=f43,f60,f170,f168,f116,f6&ut=b2884a393a59ad64002292a3e90d46a5";

    public record IndexSnapshot(Long latestX100, Long prevCloseX100, BigDecimal changePct,
                                BigDecimal turnoverRate, BigDecimal totalMarketCapYuan, BigDecimal amountYuan) {
    }

    public IndexSnapshot fetch(String indexSecid) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(SNAPSHOT_URL, indexSecid));
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                return null;
            }
            Long latest = readLong(data, "f43");
            Long prev = readLong(data, "f60");
            BigDecimal changePct = readScaled(data, "f170");
            BigDecimal turnover = readScaled(data, "f168");
            BigDecimal totalMv = readDecimal(data, "f116");
            BigDecimal amount = readDecimal(data, "f6");
            if (latest == null || latest <= 0) {
                return null;
            }
            return new IndexSnapshot(latest, prev, changePct, turnover, totalMv, amount);
        } catch (Exception e) {
            log.warn("Index snapshot fetch failed for {}: {}", indexSecid, e.getMessage());
            return null;
        }
    }

    private static Long readLong(JsonNode data, String field) {
        JsonNode node = data.path(field);
        return node.isMissingNode() || node.isNull() ? null : node.asLong();
    }

    private static BigDecimal readDecimal(JsonNode data, String field) {
        JsonNode node = data.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String s = node.asText();
        if (s.isBlank() || "-".equals(s)) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** ×100 标度字段 → 实际百分值 */
    private static BigDecimal readScaled(JsonNode data, String field) {
        BigDecimal v = readDecimal(data, field);
        return v == null ? null : v.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
    }
}
