package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 东方财富板块 Provider（板块工具的数据源）
 *
 * 个股所属板块: push2.eastmoney.com/api/qt/slist/get?spt=3（返回全部所属板块 BK 代码+名称+今日涨跌幅）
 * 板块今日行情: push2.eastmoney.com/api/qt/stock/get（secid=90.BKxxxx，f170=涨跌幅×100）
 */
@Slf4j
@Component
public class EastmoneySectorProvider {

    private static final String STOCK_SECTORS_URL =
            "https://push2.eastmoney.com/api/qt/slist/get"
                    + "?spt=3&fltt=2&secid=%s&fields=f12,f14,f3&pn=1&pz=100&po=0&fid=f3"
                    + "&ut=b2884a393a59ad64002292a3e90d46a5";

    public record StockSector(String code, String name, BigDecimal changePct) {
    }

    /** 个股所属板块列表（BK 代码/名称/今日涨跌幅），无数据返回空列表 */
    public List<StockSector> stockSectors(String secid) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(STOCK_SECTORS_URL, secid));
            JsonNode data = root.path("data").path("diff");
            if (!data.isObject() && !data.isArray()) {
                return List.of();
            }
            List<StockSector> out = new ArrayList<>();
            for (JsonNode node : data) {
                String code = node.path("f12").asText("");
                if (code.isBlank()) {
                    continue;
                }
                out.add(new StockSector(code, node.path("f14").asText(code),
                        readPct(node.path("f3"))));
            }
            return out;
        } catch (Exception e) {
            log.warn("stock sectors fetch failed for {}: {}", secid, e.getMessage());
            return List.of();
        }
    }

    private static BigDecimal readPct(JsonNode node) {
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
}
