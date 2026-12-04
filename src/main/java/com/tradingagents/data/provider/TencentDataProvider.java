package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 腾讯行情数据 Provider (备用行情源)
 *
 * 接口: web.ifzq.gtimg.cn/appstock/app/fqkline/get?param={secid},{period},,,{count},qfq
 * 返回节点名随周期变化: 前复权 qfqday/qfqweek/qfqmonth, 无复权 day/week/month
 * 返回行格式: [date, open, close, high, low, volume, ...] (注意顺序与东财不同)
 * secid 格式: sh000001 / sz399001 / sh600519
 *
 * 调用点: AnalysisService.loadMarketContexts (指数走势上下文)
 *   tencentProvider.fetchKlineDataBySecid("sh000001", 20, 101)
 *   MarketDataService.fetchKlinesWithFallback (东财K线失败/空数据时的备用源)
 */
@Slf4j
@Component
public class TencentDataProvider {

    private static final String KLINE_URL =
            "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=%s,%s,,,%d,qfq";

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /**
     * 拉取 K 线数据
     * @param secid 腾讯代码格式: sh000001 / sz399001 / sh600519
     * @param days  条数
     * @param klt   周期: 101=日线 102=周线 103=月线 (与东财枚举保持一致，内部转换)
     */
    public List<KlineRecord> fetchKlineDataBySecid(String secid, int days, int klt) {
        List<KlineRecord> records = new ArrayList<>();
        String period = toPeriod(klt);
        try {
            String url = String.format(KLINE_URL, secid, period, days);
            JsonNode root = JsonHttpClient.getJson(url);
            JsonNode data = root.path("data").path(secid);
            // 节点名随周期变化: 前复权 qfqday/qfqweek/qfqmonth, 无复权 day/week/month
            JsonNode rows = data.path("qfq" + period);
            if (!rows.isArray() || rows.isEmpty()) {
                rows = data.path(period);
            }
            if (!rows.isArray()) {
                log.warn("Tencent kline empty: secid={}", secid);
                return records;
            }
            for (JsonNode row : rows) {
                if (!row.isArray() || row.size() < 6) continue;
                try {
                    records.add(new KlineRecord(
                            LocalDate.parse(row.get(0).asText(), FMT),   // 日期
                            new BigDecimal(row.get(1).asText()),         // 开盘
                            new BigDecimal(row.get(3).asText()),         // 最高
                            new BigDecimal(row.get(4).asText()),         // 最低
                            new BigDecimal(row.get(2).asText()),         // 收盘
                            (long) row.get(5).asDouble(),                // 成交量
                            null,                                        // 成交额(腾讯该接口未返回)
                            null,                                        // 涨跌幅
                            null,                                        // 振幅
                            null,                                        // 涨跌额
                            null                                         // 换手率
                    ));
                } catch (Exception ignoreRow) {
                    log.debug("Skip malformed tencent row for {}: {}", secid, row);
                }
            }
        } catch (Exception e) {
            log.error("Tencent kline fetch failed: secid={}, err={}", secid, e.getMessage());
        }
        return records;
    }

    /**
     * 大盘指数近期走势上下文（上证指数/创业板指/科创50 近20日日线摘要）。
     * 底层 fetchKlineDataBySecid 内部容错（失败返回空列表），故部分指数缺失时返回
     * 仅含标题头的文本；全部失败由调用方按空内容处理。
     */
    public String buildIndexTrendContext() {
        StringBuilder sb = new StringBuilder("=== 大盘指数近期走势 ===\n\n");
        String[][] indices = {{"sh000001", "上证指数"}, {"sz399006", "创业板指"}, {"sh000688", "科创50"}};
        int loaded = 0;
        for (String[] idx : indices) {
            List<KlineRecord> records = fetchKlineDataBySecid(idx[0], 20, 101);
            if (records.isEmpty()) {
                continue;
            }
            loaded++;
            KlineRecord last = records.get(records.size() - 1);
            KlineRecord first = records.get(0);
            double changePct = (last.close().doubleValue() - first.close().doubleValue())
                    / first.close().doubleValue() * 100;
            sb.append(idx[1]).append("(").append(idx[0]).append("): ");
            sb.append(String.format("近%d日涨跌 %.2f%% | 最新收盘 %.2f | 最高 %.2f | 最低 %.2f\n",
                    records.size(), changePct, last.close().doubleValue(),
                    records.stream().mapToDouble(r -> r.high().doubleValue()).max().orElse(0),
                    records.stream().mapToDouble(r -> r.low().doubleValue()).min().orElse(0)));
        }
        if (loaded == 0) {
            log.warn("Index trend context built empty - all 3 indices failed to fetch");
        }
        return sb.toString();
    }

    /** 6位代码 → 腾讯 secid (sh600519 / sz000001) */
    public static String toTencentCode(String code) {
        String c = code.trim();
        char head = c.charAt(0);
        return (head == '6' || head == '9' || head == '5') ? "sh" + c : "sz" + c;
    }

    private static String toPeriod(int klt) {
        return switch (klt) {
            case 102 -> "week";
            case 103 -> "month";
            default -> "day";
        };
    }
}
