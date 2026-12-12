package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 东方财富涨跌停池 Provider（涨跌停统计工具的数据源）
 *
 * 接口: push2ex getTopicZTPool / getTopicDTPool
 *   ut 固定为 7eea3edcaed734bea9cbfc24409ed989（旧 token 返回 rc:205）,
 *   date=YYYYMMDD; pool[].c=代码 n=名称 lbc=连板数
 *   池子只保留当前交易段数据（历史日期返回空，qdate 恒为最新交易日）
 */
@Slf4j
@Component
public class EastmoneyLimitPoolProvider {

    public record PoolRow(String code, String name, int lbc) {
    }

    /** 池查询结果：total=当日家数, rows=明细（lbc 仅涨停池有值） */
    public record LimitPool(int total, List<PoolRow> rows) {
    }

    private static final DateTimeFormatter COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final String UT = "7eea3edcaed734bea9cbfc24409ed989";

    /** 涨停池；接口失败或非当前交易日返回 null */
    public LimitPool ztPool(LocalDate date) {
        return fetchPool("getTopicZTPool", "fbt:asc", date);
    }

    /** 跌停池；接口失败或非当前交易日返回 null */
    public LimitPool dtPool(LocalDate date) {
        return fetchPool("getTopicDTPool", "fund:asc", date);
    }

    /**
     * 池子只保留当前交易段数据（历史日期返回空，qdate 恒为最新交易日），
     * 请求日与 qdate 不符时返回 null，避免把当日池子当历史日输出。
     */
    private LimitPool fetchPool(String endpoint, String sort, LocalDate date) {
        try {
            String url = "https://push2ex.eastmoney.com/" + endpoint
                    + "?ut=" + UT + "&dpt=wz.ztzt&Pageindex=0&pagesize=10000"
                    + "&sort=" + sort.replace(":", "%3A") + "&date=" + date.format(COMPACT);
            JsonNode root = JsonHttpClient.getJson(url);
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                return null;
            }
            if (!COMPACT.format(date).equals(data.path("qdate").asText())) {
                log.info("Limit pool {} only holds current session (qdate={}), skip {}",
                        endpoint, data.path("qdate").asText(), date);
                return null;
            }
            int total = data.path("tc").asInt(0);
            List<PoolRow> rows = new ArrayList<>();
            JsonNode pool = data.path("pool");
            if (pool.isArray()) {
                for (JsonNode row : pool) {
                    rows.add(new PoolRow(
                            row.path("c").asText(null),
                            row.path("n").asText(null),
                            row.path("lbc").asInt(0)));
                }
            }
            return new LimitPool(total, rows);
        } catch (Exception e) {
            log.warn("Limit pool fetch failed for {} {}: {}", endpoint, date, e.getMessage());
            return null;
        }
    }
}
