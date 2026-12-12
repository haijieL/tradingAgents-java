package com.tradingagents.tools.support;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 交易日窗口与回退。
 * 节假日按「数据源无 bar 即非交易日」近似，已知近似项。
 */
public final class TradingDays {

    /** 当日数据稳定时点：本地时刻小时数 ≥ 19 才认为当日日频数据可用 */
    public static final int DATA_STABLE_HOUR = 19;

    private TradingDays() {
    }

    /**
     * 稳定数据 cutoff：maxStable = 今天（now.hour ≥ 19）或昨天，effective = min(请求日, maxStable)。
     * 对任意请求日生效（请求更早的日期不受影响）。
     */
    public static LocalDate applyStableDataCutoff(LocalDate requested, LocalDate today, int nowHour) {
        LocalDate maxStable = nowHour >= DATA_STABLE_HOUR ? today : today.minusDays(1);
        return requested.isBefore(maxStable) ? requested : maxStable;
    }

    /** cutoff 生效时的说明行（默认 subject） */
    public static String stableCutoffNote(String requested, String effective) {
        return stableCutoffNote(requested, effective, "当日收盘后日频数据");
    }

    /** cutoff 生效时的说明行（自定义 subject） */
    public static String stableCutoffNote(String requested, String effective, String subject) {
        if (requested == null || effective == null || requested.equals(effective)) {
            return "";
        }
        return "当前尚无 " + requested + " 的" + subject + "，本次分析按前一可用交易日 "
                + effective + " 的口径执行。";
    }

    /** 在降序交易日序列里取不晚于 candidate 的最近交易日；找不到返回 empty */
    public static Optional<LocalDate> mostRecentTradingDay(LocalDate candidate, List<LocalDate> tradingDaysDescending) {
        for (LocalDate date : tradingDaysDescending) {
            if (!date.isAfter(candidate)) {
                return Optional.of(date);
            }
        }
        return Optional.empty();
    }

    /** 输入日期无可用数据、已切换最近交易日的说明行 */
    public static String rollbackNote(String requested, String effective) {
        return "说明: 输入日期 " + requested + " 无可用数据，已切换到最近交易日 " + effective;
    }
}
