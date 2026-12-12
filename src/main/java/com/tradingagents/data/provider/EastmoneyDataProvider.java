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
 * 东方财富行情数据 Provider
 *
 * 接口:
 *  - K线: push2his.eastmoney.com/api/qt/stock/kline/get
 *    klt: 101=日线, 102=周线, 103=月线
 *    beg/end: yyyyMMdd 起止日期 (beg=0&end=20500101 组合下服务端忽略 lmt、返回
 *    上市以来全量历史, 故拉取范围必须用日期区间控制, 不能依赖 lmt)
 *    fields2 顺序: f51日期,f52开盘,f53收盘,f54最高,f55最低,f56成交量,f57成交额,
 *                  f58振幅,f59涨跌幅,f60涨跌额,f61换手率
 *  - 快照: push2.eastmoney.com/api/qt/stock/get (f58=名称, f127=行业 等)
 */
@Slf4j
@Component
public class EastmoneyDataProvider {

    public static final int KLT_DAILY = 101;
    public static final int KLT_WEEKLY = 102;
    public static final int KLT_MONTHLY = 103;

    private static final String KLINE_URL =
            "https://push2his.eastmoney.com/api/qt/stock/kline/get"
                    + "?secid=%s&klt=%d&fqt=%d&beg=%s&end=%s"
                    + "&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61";

    private static final String SNAPSHOT_URL =
            "https://push2.eastmoney.com/api/qt/stock/get"
                    + "?secid=%s&fields=f57,f58,f127,f116,f117,f162,f167,f168";

    /**
     * 6位股票代码 → 东财 secid
     * 6/9/5 开头 → 沪市 "1.xxxxxx"; 其余(0/2/3/4 开头) → 深市 "0.xxxxxx"
     * 调用点: AnalysisService.prepareState / restoreState
     */
    public static String toSecid(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("股票代码不能为空");
        }
        String c = code.trim();
        if (c.length() != 6) {
            throw new IllegalArgumentException("非法股票代码(需6位): " + code);
        }
        char head = c.charAt(0);
        boolean sh = head == '6' || head == '9' || head == '5';
        return (sh ? "1." : "0.") + c;
    }

    /**
     * 拉取 K 线序列 (时间正序)
     */
    public List<KlineRecord> fetchKlines(String code, int days, int klt) {
        String secid = toSecid(code);
        return fetchKlinesBySecid(secid, days, klt);
    }

    /**
     * 按 secid 拉取 K 线序列 (时间正序, 默认前复权)
     */
    public List<KlineRecord> fetchKlinesBySecid(String secid, int days, int klt) {
        return fetchKlinesBySecid(secid, days, klt, 1);
    }

    /**
     * 按 secid 拉取 K 线序列 (时间正序)
     *
     * @param fqt 复权方式: 0=不复权, 1=前复权, 2=后复权
     */
    public List<KlineRecord> fetchKlinesBySecid(String secid, int days, int klt, int fqt) {
        List<KlineRecord> records = new ArrayList<>();
        try {
            String url = klineUrl(secid, klt, days, fqt);
            JsonNode root = JsonHttpClient.getJson(url);
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                log.warn("Eastmoney kline empty: secid={}", secid);
                return records;
            }
            JsonNode klines = data.path("klines");
            if (!klines.isArray()) return records;

            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");
            for (JsonNode line : klines) {
                // 逗号分隔: date,open,close,high,low,volume,amount,amplitude,changePct,changeAmt,turnover
                String[] f = line.asText().split(",");
                if (f.length < 11) continue;
                try {
                    records.add(new KlineRecord(
                            LocalDate.parse(f[0], fmt),                    // 日期
                            parseDecimal(f[1]),                            // 开盘 f52
                            parseDecimal(f[3]),                            // 最高 f54
                            parseDecimal(f[4]),                            // 最低 f55
                            parseDecimal(f[2]),                            // 收盘 f53
                            parseLong(f[5]),                               // 成交量 f56
                            parseDecimal(f[6]),                            // 成交额 f57
                            parseDecimal(f[8]),                            // 涨跌幅 f59
                            parseDecimal(f[7]),                            // 振幅 f58
                            parseDecimal(f[9]),                            // 涨跌额 f60
                            parseDecimal(f[10])                            // 换手率 f61
                    ));
                } catch (Exception ignoreRow) {
                    log.debug("Skip malformed kline row: {}", line.asText());
                }
            }
        } catch (Exception e) {
            log.error("Eastmoney kline fetch failed: secid={}, klt={}, err=", secid, klt, e);
        }
        return records;
    }

    /**
     * K线请求 URL: days 换算为 [today-days, today] 的 yyyyMMdd 起止区间
     */
    static String klineUrl(String secid, int klt, int days) {
        return klineUrl(secid, klt, days, 1);
    }

    static String klineUrl(String secid, int klt, int days, int fqt) {
        LocalDate end = LocalDate.now();
        LocalDate beg = end.minusDays(days);
        return String.format(KLINE_URL, secid, klt, fqt,
                beg.format(DateTimeFormatter.BASIC_ISO_DATE),
                end.format(DateTimeFormatter.BASIC_ISO_DATE));
    }

    /**
     * 获取股票名称 (f58)
     */
    public String fetchStockName(String code) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(SNAPSHOT_URL, toSecid(code)));
            String name = root.path("data").path("f58").asText(null);
            return (name == null || name.isBlank() || "-".equals(name)) ? code : name;
        } catch (Exception e) {
            log.warn("Eastmoney snapshot failed for {}: {}", code, e.getMessage());
            return code;
        }
    }

    /**
     * 获取所属行业名称 (f127)
     */
    public String fetchIndustry(String code) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(SNAPSHOT_URL, toSecid(code)));
            String industry = root.path("data").path("f127").asText(null);
            return (industry == null || industry.isBlank() || "-".equals(industry)) ? "" : industry;
        } catch (Exception e) {
            return "";
        }
    }

    private static BigDecimal parseDecimal(String s) {
        return (s == null || s.isBlank() || "-".equals(s)) ? null : new BigDecimal(s);
    }

    private static Long parseLong(String s) {
        return (s == null || s.isBlank() || "-".equals(s)) ? 0L : Long.parseLong(s.split("\\.")[0]);
    }
}
