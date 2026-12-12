package com.tradingagents.tools.chip;

import com.tradingagents.data.dto.KlineRecord;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;

/**
 * 筹码分布计算（东财 CYQCalculator 算法）：
 * 全历史 K 线逐日按当日振幅区间叠加三角分布并以换手率衰减，
 * 150 档价格精度=max(0.01, 极差/149)；一字板按矩形（三角形 2 倍）落档。
 * 数值细节：x 值按 12 位有效数字截断参与求和，成本分位按
 * 「累计筹码首次超过阈值」取档，集中度=(高-低)/(高+低)。
 */
final class ChipCalculator {

    private static final int FACTOR = 150;

    record ChipMetrics(double benefitPart, double avgCost,
                       double cost90Low, double cost90High, double concentration90,
                       double cost70Low, double cost70High, double concentration70) {
    }

    private ChipCalculator() {
    }

    /**
     * 计算第 index 根 K 线（含此前全部历史）的筹码指标。
     * K 线序列须按日期升序；换手率缺失按 0 处理（当日分布不衰减历史筹码）。
     */
    static ChipMetrics compute(List<KlineRecord> bars, int index) {
        List<KlineRecord> kdata = bars.subList(0, Math.max(1, index + 1));

        double maxprice = 0;
        double minprice = 0;
        for (KlineRecord e : kdata) {
            double high = e.high().doubleValue();
            double low = e.low().doubleValue();
            maxprice = maxprice == 0 ? high : Math.max(maxprice, high);
            minprice = minprice == 0 ? low : Math.min(minprice, low);
        }

        double accuracy = Math.max(0.01, (maxprice - minprice) / (FACTOR - 1));
        double[] xdata = new double[FACTOR];

        for (KlineRecord e : kdata) {
            double open = e.open().doubleValue();
            double close = e.close().doubleValue();
            double high = e.high().doubleValue();
            double low = e.low().doubleValue();
            double avg = (open + close + high + low) / 4;
            double rate = e.turnover() == null ? 0 : e.turnover().doubleValue() / 100;
            double turnoverRate = Math.min(1, rate != 0 && !Double.isNaN(rate) ? rate : 0);

            int highBin = (int) Math.floor((high - minprice) / accuracy);
            int lowBin = (int) Math.ceil((low - minprice) / accuracy);
            double g0 = high == low ? FACTOR - 1 : 2 / (high - low);
            int avgBin = (int) Math.floor((avg - minprice) / accuracy);

            for (int n = 0; n < FACTOR; n++) {
                xdata[n] *= 1 - turnoverRate;
            }

            if (high == low) {
                xdata[avgBin] += g0 * turnoverRate / 2;
            } else {
                for (int j = lowBin; j <= highBin; j++) {
                    double curprice = minprice + accuracy * j;
                    if (curprice <= avg) {
                        if (Math.abs(avg - low) < 1e-8) {
                            xdata[j] += g0 * turnoverRate;
                        } else {
                            xdata[j] += (curprice - low) / (avg - low) * g0 * turnoverRate;
                        }
                    } else {
                        if (Math.abs(high - avg) < 1e-8) {
                            xdata[j] += g0 * turnoverRate;
                        } else {
                            xdata[j] += (high - curprice) / (high - avg) * g0 * turnoverRate;
                        }
                    }
                }
            }
        }

        double currentPrice = bars.get(index).close().doubleValue();
        double totalChips = 0;
        for (int i = 0; i < FACTOR; i++) {
            totalChips += precision12(xdata[i]);
        }

        double cost90Low = costByChip(xdata, totalChips * 0.05, minprice, accuracy);
        double cost90High = costByChip(xdata, totalChips * 0.95, minprice, accuracy);
        double cost70Low = costByChip(xdata, totalChips * 0.15, minprice, accuracy);
        double cost70High = costByChip(xdata, totalChips * 0.85, minprice, accuracy);

        double benefitPart = benefitPart(xdata, totalChips, currentPrice, minprice, accuracy);
        return new ChipMetrics(
                benefitPart,
                fixed2(costByChip(xdata, totalChips * 0.5, minprice, accuracy)),
                fixed2(cost90Low), fixed2(cost90High),
                cost90Low + cost90High == 0 ? 0 : (cost90High - cost90Low) / (cost90Low + cost90High),
                fixed2(cost70Low), fixed2(cost70High),
                cost70Low + cost70High == 0 ? 0 : (cost70High - cost70Low) / (cost70Low + cost70High));
    }

    /** 累计筹码首次超过 chip 的档位价格（未超保持 0） */
    private static double costByChip(double[] xdata, double chip, double minprice, double accuracy) {
        double result = 0;
        double sum = 0;
        for (int i = 0; i < FACTOR; i++) {
            double x = precision12(xdata[i]);
            if (sum + x > chip) {
                result = minprice + i * accuracy;
                break;
            }
            sum += x;
        }
        return result;
    }

    private static double benefitPart(double[] xdata, double totalChips, double price, double minprice, double accuracy) {
        double below = 0;
        for (int i = 0; i < FACTOR; i++) {
            if (price >= minprice + i * accuracy) {
                below += precision12(xdata[i]);
            }
        }
        return totalChips == 0 ? 0 : below / totalChips;
    }

    /** toPrecision(12)：按 12 位有效数字参与后续运算 */
    private static double precision12(double v) {
        return Double.parseDouble(new BigDecimal(v, new MathContext(12)).toString());
    }

    /** toFixed(2) */
    private static double fixed2(double v) {
        return Double.parseDouble(BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
    }
}
