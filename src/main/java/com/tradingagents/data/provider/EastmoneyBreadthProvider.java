package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 东方财富全市场涨跌分布 Provider（涨跌停统计工具的涨跌家数数据源）
 *
 * 接口: push2 clist 全市场沪深A股快照（fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23）,
 *   f3=当日涨跌幅。快照只反映当前交易日，服务端单页上限实测 100 条，需分页拉满。
 * 分档口径:
 *   上涨>0 / 下跌<0 / 平盘=0; 涨幅>=5、[3,5)、跌幅<=-5、(-5,-3]
 */
@Slf4j
@Component
public class EastmoneyBreadthProvider {

    public record BreadthStats(long up, long down, long flat,
                               long upGte5, long up3to5, long downLteMinus5, long down3to5) {
        public long total() {
            return up + down + flat;
        }
    }

    private static final String CLIST_URL =
            "https://push2.eastmoney.com/api/qt/clist/get"
                    + "?pn=%d&pz=100&po=1&np=1&fltt=2&invt=2&fid=f3"
                    + "&fs=m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23&fields=f3"
                    + "&ut=b2884a393a59ad64002292a3e90d46a5";

    private static final int MAX_PAGES = 80;

    /** 聚合全市场当日涨跌分布；接口失败/无数据返回 null */
    public BreadthStats snapshotDistribution() {
        try {
            long up = 0, down = 0, flat = 0, upGte5 = 0, up3to5 = 0, downLte5 = 0, down3to5 = 0;
            long total = 0;
            int seen = 0;
            for (int pn = 1; pn <= MAX_PAGES; pn++) {
                PageResult page = fetchPage(pn);
                if (page == null) {
                    break;
                }
                if (pn == 1) {
                    total = page.total;
                }
                for (double pct : page.pcts) {
                    seen++;
                    if (pct > 0) {
                        up++;
                    } else if (pct < 0) {
                        down++;
                    } else {
                        flat++;
                    }
                    if (pct >= 5) {
                        upGte5++;
                    } else if (pct >= 3) {
                        up3to5++;
                    }
                    if (pct <= -5) {
                        downLte5++;
                    } else if (pct <= -3) {
                        down3to5++;
                    }
                }
                if (page.pcts.isEmpty() || seen >= total) {
                    break;
                }
            }
            if (seen == 0) {
                return null;
            }
            return new BreadthStats(up, down, flat, upGte5, up3to5, downLte5, down3to5);
        } catch (Exception e) {
            log.warn("Breadth distribution snapshot failed: {}", e.getMessage());
            return null;
        }
    }

    record PageResult(long total, java.util.List<Double> pcts) {
    }

    /** 单页拉取（包可见供测试覆写） */
    PageResult fetchPage(int pn) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(CLIST_URL, pn));
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                return null;
            }
            List<Double> pcts = new ArrayList<>();
            JsonNode diff = data.path("diff");
            if (diff.isArray()) {
                for (JsonNode row : diff) {
                    JsonNode f3 = row.path("f3");
                    if (f3.isMissingNode() || f3.isNull() || "-".equals(f3.asText())) {
                        continue;
                    }
                    try {
                        pcts.add(f3.asDouble());
                    } catch (NumberFormatException ignore) {
                    }
                }
            }
            return new PageResult(data.path("total").asLong(0), pcts);
        } catch (Exception e) {
            log.warn("Breadth clist page {} failed: {}", pn, e.getMessage());
            return null;
        }
    }
}
