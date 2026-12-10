package com.tradingagents.data.indicator;

import com.tradingagents.data.entity.KlineDaily;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 技术指标计算引擎 (纯 Java 实现，无第三方依赖)
 * 覆盖: MA / EMA / MACD / RSI / KDJ / BOLL / 量价特征
 * 供 MarketDataService 生成 technical_indicators 上下文
 */
public final class TechnicalIndicators {

    private TechnicalIndicators() {}

    /** MACD 计算结果 */
    public record MacdResult(BigDecimal dif, BigDecimal dea, BigDecimal macd) {}

    /** KDJ 计算结果 */
    public record KdjResult(BigDecimal k, BigDecimal d, BigDecimal j) {}

    /** BOLL 计算结果 */
    public record BollResult(BigDecimal upper, BigDecimal mid, BigDecimal lower) {}

    // ===== 基础序列 =====

    /** 简单移动平均，返回最近一期的 MA 值 */
    public static BigDecimal ma(List<BigDecimal> closes, int period) {
        if (closes == null || closes.size() < period) return null;
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = closes.size() - period; i < closes.size(); i++) {
            sum = sum.add(closes.get(i));
        }
        return sum.divide(BigDecimal.valueOf(period), 4, RoundingMode.HALF_UP);
    }

    /** 指数移动平均序列 (标准 EMA，alpha = 2/(period+1)) */
    public static List<BigDecimal> emaSeries(List<BigDecimal> values, int period) {
        List<BigDecimal> out = new ArrayList<>();
        if (values == null || values.size() < period) return out;
        BigDecimal alpha = BigDecimal.valueOf(2.0 / (period + 1));
        // 初始值取前 period 个的 SMA
        BigDecimal seed = ma(values.subList(0, period), period);
        out.add(seed);
        for (int i = period; i < values.size(); i++) {
            BigDecimal prev = out.get(out.size() - 1);
            // alpha 是循环小数，递推必须逐轮截断精度，否则小数位无限膨胀
            BigDecimal cur = values.get(i).multiply(alpha).add(prev.multiply(BigDecimal.ONE.subtract(alpha)))
                    .setScale(8, RoundingMode.HALF_UP);
            out.add(cur);
        }
        return out;
    }

    /** MACD (12, 26, 9) — 返回最近一期 DIF / DEA / MACD 柱 */
    public static MacdResult macd(List<BigDecimal> closes) {
        if (closes == null || closes.size() < 35) return null;
        List<BigDecimal> emaFast = emaSeries(closes, 12);
        List<BigDecimal> emaSlow = emaSeries(closes, 26);

        // DIF 序列 (快慢 EMA 对齐尾部)
        int diffLen = Math.min(emaFast.size(), emaSlow.size());
        List<BigDecimal> dif = new ArrayList<>(diffLen);
        for (int i = 0; i < diffLen; i++) {
            dif.add(emaFast.get(emaFast.size() - diffLen + i).subtract(emaSlow.get(emaSlow.size() - diffLen + i)));
        }
        List<BigDecimal> dea = emaSeries(dif, 9);
        if (dea.isEmpty()) return null;
        BigDecimal difLast = dif.get(dif.size() - 1);
        BigDecimal deaLast = dea.get(dea.size() - 1);
        BigDecimal bar = difLast.subtract(deaLast).multiply(BigDecimal.valueOf(2));
        return new MacdResult(difLast, deaLast, bar);
    }

    /** RSI (Wilder 平滑) */
    public static BigDecimal rsi(List<BigDecimal> closes, int period) {
        if (closes == null || closes.size() < period + 1) return null;
        BigDecimal avgGain = BigDecimal.ZERO;
        BigDecimal avgLoss = BigDecimal.ZERO;
        for (int i = 1; i <= period; i++) {
            BigDecimal diff = closes.get(i).subtract(closes.get(i - 1));
            if (diff.signum() >= 0) avgGain = avgGain.add(diff);
            else avgLoss = avgLoss.add(diff.abs());
        }
        avgGain = avgGain.divide(BigDecimal.valueOf(period), 8, RoundingMode.HALF_UP);
        avgLoss = avgLoss.divide(BigDecimal.valueOf(period), 8, RoundingMode.HALF_UP);
        for (int i = period + 1; i < closes.size(); i++) {
            BigDecimal diff = closes.get(i).subtract(closes.get(i - 1));
            BigDecimal gain = diff.signum() > 0 ? diff : BigDecimal.ZERO;
            BigDecimal loss = diff.signum() < 0 ? diff.abs() : BigDecimal.ZERO;
            avgGain = avgGain.multiply(BigDecimal.valueOf(period - 1)).add(gain)
                    .divide(BigDecimal.valueOf(period), 8, RoundingMode.HALF_UP);
            avgLoss = avgLoss.multiply(BigDecimal.valueOf(period - 1)).add(loss)
                    .divide(BigDecimal.valueOf(period), 8, RoundingMode.HALF_UP);
        }
        if (avgLoss.signum() == 0) return BigDecimal.valueOf(100);
        BigDecimal rs = avgGain.divide(avgLoss, 8, RoundingMode.HALF_UP);
        return BigDecimal.valueOf(100).subtract(BigDecimal.valueOf(100).divide(BigDecimal.ONE.add(rs), 4, RoundingMode.HALF_UP));
    }

    /** KDJ (9, 3, 3) */
    public static KdjResult kdj(List<KlineDaily> klines) {
        if (klines == null || klines.size() < 9) return null;
        BigDecimal kPrev = BigDecimal.valueOf(50);
        BigDecimal dPrev = BigDecimal.valueOf(50);
        BigDecimal k = null, d = null;
        for (int i = 8; i < klines.size(); i++) {
            List<KlineDaily> window = klines.subList(i - 8, i + 1);
            BigDecimal hh = window.stream().map(KlineDaily::getHigh).max(BigDecimal::compareTo).orElse(null);
            BigDecimal ll = window.stream().map(KlineDaily::getLow).min(BigDecimal::compareTo).orElse(null);
            BigDecimal close = klines.get(i).getClose();
            if (hh == null || ll == null || hh.compareTo(ll) == 0) continue;
            BigDecimal rsv = close.subtract(ll).divide(hh.subtract(ll), 8, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100));
            k = kPrev.multiply(BigDecimal.valueOf(2)).divide(BigDecimal.valueOf(3), 8, RoundingMode.HALF_UP)
                    .add(rsv.divide(BigDecimal.valueOf(3), 8, RoundingMode.HALF_UP));
            d = dPrev.multiply(BigDecimal.valueOf(2)).divide(BigDecimal.valueOf(3), 8, RoundingMode.HALF_UP)
                    .add(k.divide(BigDecimal.valueOf(3), 8, RoundingMode.HALF_UP));
            kPrev = k;
            dPrev = d;
        }
        if (k == null || d == null) return null;
        BigDecimal j = BigDecimal.valueOf(3).multiply(k).subtract(BigDecimal.valueOf(2).multiply(d));
        return new KdjResult(k, d, j);
    }

    /** 布林带 (20, 2) */
    public static BollResult boll(List<BigDecimal> closes, int period, int mult) {
        if (closes == null || closes.size() < period) return null;
        BigDecimal mid = ma(closes, period);
        BigDecimal variance = BigDecimal.ZERO;
        for (int i = closes.size() - period; i < closes.size(); i++) {
            BigDecimal diff = closes.get(i).subtract(mid);
            variance = variance.add(diff.multiply(diff));
        }
        double std = Math.sqrt(variance.divide(BigDecimal.valueOf(period), 10, RoundingMode.HALF_UP).doubleValue());
        BigDecimal stdDev = BigDecimal.valueOf(std).setScale(8, RoundingMode.HALF_UP);
        BigDecimal width = stdDev.multiply(BigDecimal.valueOf(mult));
        return new BollResult(mid.add(width), mid, mid.subtract(width));
    }

    // ===== 摘要生成 =====

    /**
     * 生成单级别 K 线的技术指标摘要文本
     * 供 MarketDataService.buildIndicatorSummary / buildMultiTimeframeIndicators 使用
     */
    public static String summarize(String levelName, List<KlineDaily> klines) {
        if (klines == null || klines.size() < 10) {
            return "### " + levelName + "\n数据不足，无法计算指标\n";
        }
        // 调用点传入的是倒序列表，统一转为时间正序
        List<KlineDaily> asc = new ArrayList<>(klines);
        asc.sort((a, b) -> a.getTradeDate().compareTo(b.getTradeDate()));

        List<BigDecimal> closes = asc.stream().map(KlineDaily::getClose).toList();
        List<BigDecimal> highs = asc.stream().map(KlineDaily::getHigh).toList();
        List<BigDecimal> lows = asc.stream().map(KlineDaily::getLow).toList();
        List<BigDecimal> volumes = asc.stream().map(k -> BigDecimal.valueOf(k.getVolume() == null ? 0 : k.getVolume())).toList();

        StringBuilder sb = new StringBuilder();
        sb.append("### ").append(levelName).append("\n");

        KlineDaily last = asc.get(asc.size() - 1);
        sb.append("最新交易日: ").append(last.getTradeDate())
                .append(" | 收盘: ").append(last.getClose())
                .append(" | 涨跌幅: ").append(last.getChangePct()).append("%\n");

        appendMa(sb, "MA5", ma(closes, 5));
        appendMa(sb, "MA10", ma(closes, 10));
        appendMa(sb, "MA20", ma(closes, 20));
        appendMa(sb, "MA60", ma(closes, 60));

        MacdResult macd = macd(closes);
        if (macd != null) {
            sb.append("MACD(12,26,9): DIF=").append(macd.dif())
                    .append(", DEA=").append(macd.dea())
                    .append(", 柱=").append(macd.macd())
                    .append(macd.macd().signum() > 0 ? " (多头)" : " (空头)").append("\n");
        }

        BigDecimal rsi14 = rsi(closes, 14);
        if (rsi14 != null) {
            sb.append("RSI(14): ").append(rsi14);
            if (rsi14.doubleValue() >= 70) sb.append(" (超买)");
            else if (rsi14.doubleValue() <= 30) sb.append(" (超卖)");
            sb.append("\n");
        }

        KdjResult kdj = kdj(asc);
        if (kdj != null) {
            sb.append("KDJ(9,3,3): K=").append(kdj.k()).append(", D=").append(kdj.d()).append(", J=").append(kdj.j()).append("\n");
        }

        BollResult boll = boll(closes, 20, 2);
        if (boll != null) {
            sb.append("BOLL(20,2): 上轨=").append(boll.upper())
                    .append(", 中轨=").append(boll.mid())
                    .append(", 下轨=").append(boll.lower()).append("\n");
        }

        // 量能特征: 近5日均量 vs 前20日均量
        if (volumes.size() >= 20) {
            BigDecimal vol5 = ma(volumes.subList(volumes.size() - 5, volumes.size()), 5);
            BigDecimal vol20 = ma(volumes.subList(volumes.size() - 20, volumes.size()), 20);
            if (vol5 != null && vol20 != null && vol20.signum() > 0) {
                double ratio = vol5.divide(vol20, 4, RoundingMode.HALF_UP).doubleValue();
                sb.append("量能: 近5日均量/近20日均量 = ").append(ratio)
                        .append(ratio >= 1.5 ? " (放量)" : ratio <= 0.7 ? " (缩量)" : " (平量)").append("\n");
            }
        }
        sb.append("\n");
        return sb.toString();
    }

    private static void appendMa(StringBuilder sb, String name, BigDecimal value) {
        if (value != null) {
            sb.append(name).append(": ").append(value).append("\n");
        }
    }
}
