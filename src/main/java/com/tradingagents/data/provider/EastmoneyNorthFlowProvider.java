package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 东方财富沪深港通快照 Provider（北向资金工具的数据源）
 *
 * 接口: push2 kamt/get — hk2sh=北向沪股通, hk2sz=北向深股通
 *   dayNetAmtIn 单位万元; status=3 表示当日额度/净流入数据停止披露
 *   (2024-08 起北向净流入不再逐日披露, 实测两通道 dayNetAmtIn=0.0 status=3)
 */
@Slf4j
@Component
public class EastmoneyNorthFlowProvider {

    private static final String KAMT_URL =
            "https://push2.eastmoney.com/api/qt/kamt/get"
                    + "?ut=b2884a393a59ad64002292a3e90d46a5&fields1=f1,f2,f3,f4"
                    + "&fields2=f51,f52,f53,f54,f55,f56&dpt=wz.hsgt";

    /** 北向单日快照（万元） */
    public record NorthFlowSnapshot(BigDecimal hgtWanYuan, BigDecimal sgtWanYuan) {
    }

    /**
     * 拉取北向当日快照；两通道均无披露值（全 0 或接口失败）返回 null
     */
    public NorthFlowSnapshot fetch() {
        try {
            JsonNode root = JsonHttpClient.getJson(KAMT_URL);
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                return null;
            }
            BigDecimal hgt = dayNetAmtIn(data.path("hk2sh"));
            BigDecimal sgt = dayNetAmtIn(data.path("hk2sz"));
            if (hgt.compareTo(BigDecimal.ZERO) == 0 && sgt.compareTo(BigDecimal.ZERO) == 0) {
                return null;
            }
            return new NorthFlowSnapshot(hgt, sgt);
        } catch (Exception e) {
            log.warn("North flow snapshot fetch failed: {}", e.getMessage());
            return null;
        }
    }

    private static BigDecimal dayNetAmtIn(JsonNode channel) {
        JsonNode node = channel.path("dayNetAmtIn");
        if (node.isMissingNode() || node.isNull()) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(node.asText());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }
}
