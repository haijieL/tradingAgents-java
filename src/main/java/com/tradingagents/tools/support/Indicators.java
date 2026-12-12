package com.tradingagents.tools.support;

import java.util.Arrays;

/**
 * 手写指标库，无第三方依赖。
 * <ul>
 *   <li>EMA(span)：adjust=False 递推，首值=首样本（pandas ewm 语义）</li>
 *   <li>MACD：DIF=EMA12−EMA26，DEA=DIF 的 EMA9，柱=(DIF−DEA)×2</li>
 *   <li>Wilder RSI：前 period 个无值，种子=前 period 涨跌幅简单平均，其后 avg=(avg·(p−1)+x)/p；
 *       avgGain+avgLoss=0 → NaN，avgLoss=0 且 avgGain>0 → 100（numpy 除零得 inf 的等价结果）</li>
 *   <li>stockstats RSI：ewm(alpha=1/window, adjust=False) 平滑涨跌幅，种子=首个涨跌，自 index 1 起有效</li>
 *   <li>KDJ(9)：RSV=9 日极值窗口，K=RSV 的 ewm(com=2)（α=1/3，种子=首个 RSV），D=K 的 ewm(com=2)，
 *       J=3K−2D；窗口重合时与 pandas 一致产出 NaN/Infinity，不另设守卫</li>
 *   <li>BOLL：20 日滚动均值 ± 2 倍 20 日样本标准差（ddof=1）</li>
 * </ul>
 * 输入均为按时间升序的完整序列，输出与输入等长、未定义处为 NaN。
 */
public final class Indicators {

    private static final double NAN = Double.NaN;

    private Indicators() {
    }

    /** pandas ewm(span, adjust=False)：y0=x0，y(i)=y(i−1)+α·(x(i)−y(i−1))，α=2/(span+1) */
    public static double[] ema(double[] values, int span) {
        double alpha = 2.0 / (span + 1);
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = i == 0 ? values[0] : out[i - 1] + alpha * (values[i] - out[i - 1]);
        }
        return out;
    }

    public record Macd(double[] dif, double[] dea, double[] hist) {
    }

    /** MACD(12,26,9)：DEA 是 DIF 的 EMA9，柱=(DIF−DEA)×2 */
    public static Macd macd(double[] closes) {
        double[] ema12 = ema(closes, 12);
        double[] ema26 = ema(closes, 26);
        double[] dif = new double[closes.length];
        for (int i = 0; i < closes.length; i++) {
            dif[i] = ema12[i] - ema26[i];
        }
        double[] dea = ema(dif, 9);
        double[] hist = new double[closes.length];
        for (int i = 0; i < closes.length; i++) {
            hist[i] = (dif[i] - dea[i]) * 2;
        }
        return new Macd(dif, dea, hist);
    }

    /** Wilder (1978) RSI */
    public static double[] wilderRsi(double[] closes, int period) {
        double[] out = new double[closes.length];
        Arrays.fill(out, NAN);
        if (closes.length <= period) {
            return out;
        }
        double avgGain = 0;
        double avgLoss = 0;
        for (int i = 1; i <= period; i++) {
            double diff = closes[i] - closes[i - 1];
            avgGain += Math.max(diff, 0);
            avgLoss += Math.max(-diff, 0);
        }
        avgGain /= period;
        avgLoss /= period;
        out[period] = wilderRsiValue(avgGain, avgLoss);
        for (int i = period + 1; i < closes.length; i++) {
            double diff = closes[i] - closes[i - 1];
            avgGain = (avgGain * (period - 1) + Math.max(diff, 0)) / period;
            avgLoss = (avgLoss * (period - 1) + Math.max(-diff, 0)) / period;
            out[i] = wilderRsiValue(avgGain, avgLoss);
        }
        return out;
    }

    private static double wilderRsiValue(double avgGain, double avgLoss) {
        if (avgGain + avgLoss == 0) {
            return NAN;
        }
        return 100.0 - 100.0 / (1.0 + avgGain / avgLoss);
    }

    /** stockstats rsi 语义：ewm(alpha=1/window, adjust=False)，index 1 起有效 */
    public static double[] stockstatsRsi(double[] closes, int window) {
        double alpha = 1.0 / window;
        double[] out = new double[closes.length];
        Arrays.fill(out, NAN);
        if (closes.length < 2) {
            return out;
        }
        double avgGain = Math.max(closes[1] - closes[0], 0);
        double avgLoss = Math.max(closes[0] - closes[1], 0);
        out[1] = rsiValue(avgGain, avgLoss);
        for (int i = 2; i < closes.length; i++) {
            double diff = closes[i] - closes[i - 1];
            avgGain += alpha * (Math.max(diff, 0) - avgGain);
            avgLoss += alpha * (Math.max(-diff, 0) - avgLoss);
            out[i] = rsiValue(avgGain, avgLoss);
        }
        return out;
    }

    private static double rsiValue(double avgGain, double avgLoss) {
        // avgLoss=0 且 avgGain>0 时除零得 Infinity，公式自然收敛到 100；两者皆 0 得 NaN
        return 100.0 - 100.0 / (1.0 + avgGain / avgLoss);
    }

    public record Kdj(double[] k, double[] d, double[] j) {
    }

    /** KDJ(9)：RSV 9 日极值窗口，K/D 用 ewm(com=2)（α=1/3） */
    public static Kdj kdj(double[] highs, double[] lows, double[] closes) {
        int window = 9;
        int n = closes.length;
        double[] rsv = new double[n];
        Arrays.fill(rsv, NAN);
        for (int i = window - 1; i < n; i++) {
            double hh = maxOf(highs, i - window + 1, i);
            double ll = minOf(lows, i - window + 1, i);
            rsv[i] = (closes[i] - ll) / (hh - ll) * 100;
        }
        double[] k = ewmCom(rsv, 2);
        double[] d = ewmCom(k, 2);
        double[] j = new double[n];
        for (int i = 0; i < n; i++) {
            j[i] = 3 * k[i] - 2 * d[i];
        }
        return new Kdj(k, d, j);
    }

    /** ewm(com, adjust=False)：跳过前导 NaN，首个有效值作种子 */
    private static double[] ewmCom(double[] values, int com) {
        double alpha = 1.0 / (com + 1);
        double[] out = new double[values.length];
        Arrays.fill(out, NAN);
        double prev = NAN;
        for (int i = 0; i < values.length; i++) {
            double v = values[i];
            if (Double.isNaN(prev)) {
                if (Double.isNaN(v)) {
                    continue;
                }
                prev = v;
            } else if (!Double.isNaN(v)) {
                prev = prev + alpha * (v - prev);
            }
            out[i] = prev;
        }
        return out;
    }

    public record Boll(double[] mid, double[] upper, double[] lower) {
    }

    /** BOLL(window, k)：滚动均值 ± k 倍样本标准差（ddof=1），前 window−1 个为 NaN */
    public static Boll boll(double[] closes, int window, int k) {
        int n = closes.length;
        double[] mid = rollingMean(closes, window);
        double[] upper = new double[n];
        double[] lower = new double[n];
        Arrays.fill(upper, NAN);
        Arrays.fill(lower, NAN);
        for (int i = window - 1; i < n; i++) {
            double std = sampleStd(closes, i - window + 1, i, mid[i]);
            upper[i] = mid[i] + k * std;
            lower[i] = mid[i] - k * std;
        }
        return new Boll(mid, upper, lower);
    }

    /** 滚动算术均值，前 window−1 个为 NaN */
    public static double[] rollingMean(double[] values, int window) {
        double[] out = new double[values.length];
        Arrays.fill(out, NAN);
        double sum = 0;
        for (int i = 0; i < values.length; i++) {
            sum += values[i];
            if (i >= window) {
                sum -= values[i - window];
            }
            if (i >= window - 1) {
                out[i] = sum / window;
            }
        }
        return out;
    }

    /** 滚动均值，不足窗口时用已有样本，跳过 NaN（pandas rolling min_periods=1 语义） */
    public static double[] rollingMeanMin1(double[] values, int window) {
        double[] out = new double[values.length];
        double sum = 0;
        int valid = 0;
        for (int i = 0; i < values.length; i++) {
            double v = values[i];
            if (!Double.isNaN(v)) {
                sum += v;
                valid++;
            }
            int size = Math.min(valid, window);
            if (i >= window && !Double.isNaN(values[i - window])) {
                sum -= values[i - window];
                size = Math.min(valid, window);
            }
            out[i] = size > 0 ? sum / size : NAN;
        }
        return out;
    }

    /** 滚动样本标准差（ddof=1），有效样本 <2 → NaN，跳过 NaN，不足窗口用已有样本 */
    public static double[] rollingStdMin1(double[] values, int window) {
        double[] out = new double[values.length];
        Arrays.fill(out, NAN);
        for (int i = 0; i < values.length; i++) {
            int from = Math.max(0, i - window + 1);
            int size = 0;
            double mean = 0;
            for (int j = from; j <= i; j++) {
                if (!Double.isNaN(values[j])) {
                    mean += values[j];
                    size++;
                }
            }
            if (size < 2) {
                continue;
            }
            mean /= size;
            double ss = 0;
            for (int j = from; j <= i; j++) {
                if (!Double.isNaN(values[j])) {
                    double d = values[j] - mean;
                    ss += d * d;
                }
            }
            out[i] = Math.sqrt(ss / (size - 1));
        }
        return out;
    }

    /**
     * ewm(com, adjust=True)：y(i)=S(i)/W(i)，其中 S(i)=x(i)+(1−α)·S(i−1)、W(i)=1+(1−α)·W(i−1)，
     * S/W 以首个有效样本为种子（中国式 SMA：RSI6/12/24 用）。
     */
    public static double[] ewmComAdjustTrue(double[] values, int com) {
        double alpha = 1.0 / (com + 1);
        double[] out = new double[values.length];
        Arrays.fill(out, NAN);
        double s = NAN;
        double w = NAN;
        for (int i = 0; i < values.length; i++) {
            double v = values[i];
            if (Double.isNaN(v)) {
                continue;
            }
            if (Double.isNaN(s)) {
                s = v;
                w = 1;
            } else {
                s = v + (1 - alpha) * s;
                w = 1 + (1 - alpha) * w;
            }
            out[i] = s / w;
        }
        return out;
    }

    /** 末尾 window 个样本的算术均值（数据不足时取全部）；序列为空返回 NaN */
    public static double lastMean(double[] values, int window) {
        if (values.length == 0) {
            return NAN;
        }
        int from = Math.max(0, values.length - window);
        double sum = 0;
        for (int i = from; i < values.length; i++) {
            sum += values[i];
        }
        return sum / (values.length - from);
    }

    private static double sampleStd(double[] values, int from, int to, double mean) {
        double ss = 0;
        for (int i = from; i <= to; i++) {
            double d = values[i] - mean;
            ss += d * d;
        }
        return Math.sqrt(ss / (to - from));
    }

    private static double maxOf(double[] values, int from, int to) {
        double m = values[from];
        for (int i = from + 1; i <= to; i++) {
            m = Math.max(m, values[i]);
        }
        return m;
    }

    private static double minOf(double[] values, int from, int to) {
        double m = values[from];
        for (int i = from + 1; i <= to; i++) {
            m = Math.min(m, values[i]);
        }
        return m;
    }
}
