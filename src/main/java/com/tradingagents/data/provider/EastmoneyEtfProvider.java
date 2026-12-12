package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 东方财富基金数据 Provider（ETF 基本面工具的数据源）
 *
 * 行情: push2 ulist.np/get — f12代码 f14名称 f2最新价 f3涨跌幅 f5成交量(手) f6成交额(元)
 * 净值: api.fund.eastmoney.com/f10/lsjz — FSRQ日期 DWJZ单位净值 LJJZ累计净值
 *   JZZZL日增长率 SGZT申购状态 SHZT赎回状态, 需 Referer fundf10.eastmoney.com
 * 概况: fundf10.eastmoney.com/jbgk_{code}.html 服务端渲染表格页面解析
 */
@Slf4j
@Component
public class EastmoneyEtfProvider {

    public record EtfQuote(String code, String name, String price, String changePct,
                           String volumeHand, String amountYuan) {
    }

    /** 净值历史单行（最新在前） */
    public record NavRow(String date, String unitNav, String accumNav, String growthRate,
                         String purchaseStatus, String redemptionStatus) {
    }

    private static final String QUOTE_URL =
            "https://push2.eastmoney.com/api/qt/ulist.np/get"
                    + "?fltt=2&fields=f12,f14,f2,f3,f5,f6&secids=%s"
                    + "&ut=b2884a393a59ad64002292a3e90d46a5";

    private static final String NAV_URL =
            "https://api.fund.eastmoney.com/f10/lsjz?fundCode=%s&pageIndex=1&pageSize=%d";

    /**
     * ETF 代码 → 东财 secid：50/51/52 沪市, 15/16 深市, 其余按沪市处理
     */
    public static String etfSecid(String code) {
        String market = code.startsWith("15") || code.startsWith("16") ? "0" : "1";
        return market + "." + code;
    }

    /** 实时行情；接口失败或无该代码返回 null */
    public EtfQuote quote(String code) {
        try {
            JsonNode root = JsonHttpClient.getJson(String.format(QUOTE_URL, etfSecid(code)));
            JsonNode diff = root.path("data").path("diff");
            if (!diff.isArray() || diff.isEmpty()) {
                return null;
            }
            JsonNode row = diff.get(0);
            return new EtfQuote(
                    code,
                    row.path("f14").asText(null),
                    numericText(row, "f2"),
                    numericText(row, "f3"),
                    numericText(row, "f5"),
                    numericText(row, "f6"));
        } catch (Exception e) {
            log.warn("ETF quote fetch failed for {}: {}", code, e.getMessage());
            return null;
        }
    }

    /** 净值与申赎状态（最新在前）；接口失败返回空列表 */
    public List<NavRow> navRows(String code, int count) {
        try {
            String url = String.format(NAV_URL, code, count);
            JsonNode root = JsonHttpClient.mapper().readTree(getStringWithFundReferer(url));
            JsonNode list = root.path("Data").path("LSJZList");
            if (!list.isArray()) {
                return List.of();
            }
            List<NavRow> rows = new java.util.ArrayList<>();
            for (JsonNode row : list) {
                rows.add(new NavRow(
                        text(row, "FSRQ"),
                        text(row, "DWJZ"),
                        text(row, "LJJZ"),
                        text(row, "JZZZL"),
                        text(row, "SGZT"),
                        text(row, "SHZT")));
            }
            return rows;
        } catch (Exception e) {
            log.warn("ETF nav fetch failed for {}: {}", code, e.getMessage());
            return List.of();
        }
    }

    private static String text(JsonNode row, String field) {
        JsonNode node = row.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String s = node.asText();
        return s.isBlank() ? null : s;
    }

    private String getStringWithFundReferer(String url) throws Exception {
        var client = java.net.http.HttpClient.newHttpClient();
        var request = java.net.http.HttpRequest.newBuilder(URI.create(url))
                .timeout(java.time.Duration.ofSeconds(15))
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .header("Referer", "https://fundf10.eastmoney.com/jjjz_" + currentFundCode(url) + ".html")
                .header("Accept", "*/*")
                .GET().build();
        return client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8)).body();
    }

    private static String currentFundCode(String url) {
        Matcher m = Pattern.compile("fundCode=(\\d{6})").matcher(url);
        return m.find() ? m.group(1) : "000000";
    }

    /** 基金概况关键字段（原始文本值；取不到的键不出现） */
    public Map<String, String> overview(String code) {
        Map<String, String> result = new LinkedHashMap<>();
        try {
            String html = JsonHttpClient.getString("https://fundf10.eastmoney.com/jbgk_" + code + ".html");
            html = html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", " ");
            String text = html.replaceAll("<[^>]+>", "|");
            text = text.replaceAll("\\|{2,}", "|");
            text = text.replace("&nbsp;", " ").replace("&amp;", "&");
            putAfterKeyword(result, text, "fundType", "基金类型");
            putAfterKeyword(result, text, "trackIndex", "跟踪标的");
            putAfterKeyword(result, text, "management", "管理人");
            putAfterKeyword(result, text, "custodian", "托管人");
            putFoundDate(result, text);
            putFee(result, text, "managementFee", "管理费率");
            putFee(result, text, "custodianFee", "托管费率");
            putFundScale(result, text);
        } catch (Exception e) {
            log.warn("ETF overview fetch failed for {}: {}", code, e.getMessage());
        }
        return result;
    }

    /** `关键字|值|` 形式的线性化文本取值 */
    static void putAfterKeyword(Map<String, String> result, String text, String key, String keyword) {
        Matcher m = Pattern.compile(Pattern.quote(keyword) + "\\|([^|]+)").matcher(text);
        if (m.find()) {
            String value = m.group(1).trim();
            if (!value.isEmpty() && !"-".equals(value) && !"---".equals(value)) {
                result.put(key, value);
            }
        }
    }

    /** 页头「成立日期：<span>…</span>」与表格「成立日期/规模」两处取先出现的页头日期 */
    static void putFoundDate(Map<String, String> result, String text) {
        Matcher m = Pattern.compile("成立日期[：:][^0-9]*([0-9]{4}[年-][0-9]{1,2}[月-][0-9]{1,2})").matcher(text);
        if (m.find()) {
            result.put("foundDate", normalizeCnDate(m.group(1)));
            return;
        }
        Matcher t = Pattern.compile("成立日期/规模\\|([^|]+)").matcher(text);
        if (t.find()) {
            String cell = t.group(1);
            Matcher d = Pattern.compile("([0-9]{4})年([0-9]{1,2})月([0-9]{1,2})日").matcher(cell);
            if (d.find()) {
                result.put("foundDate", String.format("%s-%02d-%02d",
                        Integer.parseInt(d.group(1)), Integer.parseInt(d.group(2)), Integer.parseInt(d.group(3))));
            }
        }
    }

    /** 费率取数值部分（「0.15%（每年）」→「0.15」） */
    static void putFee(Map<String, String> result, String text, String key, String keyword) {
        Matcher m = Pattern.compile(Pattern.quote(keyword) + "\\|([^|]+)").matcher(text);
        if (m.find()) {
            Matcher num = Pattern.compile("[0-9]+(?:\\.[0-9]+)?").matcher(m.group(1));
            if (num.find()) {
                result.put(key, num.group());
            }
        }
    }

    /** 份额规模（「241.1959亿份」→「241.1959亿」，工具层补「 份」后缀） */
    static void putFundScale(Map<String, String> result, String text) {
        Matcher m = Pattern.compile("份额规模\\|([^|]+)").matcher(text);
        if (m.find()) {
            String value = m.group(1).trim();
            if (value.endsWith("份")) {
                value = value.substring(0, value.length() - 1);
            }
            if (!value.isEmpty()) {
                result.put("fundScale", value);
            }
        }
    }

    /** 「2012年05月04日」→「2012-05-04」；已是 ISO 形式原样返回 */
    static String normalizeCnDate(String value) {
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() == 8) {
            return digits.substring(0, 4) + "-" + digits.substring(4, 6) + "-" + digits.substring(6, 8);
        }
        return value;
    }

    private static String numericText(JsonNode row, String field) {
        JsonNode node = row.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue().toPlainString();
        }
        String s = node.asText();
        return s.isBlank() || "-".equals(s) ? null : s;
    }
}
