package com.tradingagents.tools.support;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TradingDaysTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 11);
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    @Test
    void stableCutoffRollsTodayBackBeforeNineteenOclock() {
        assertThat(TradingDays.applyStableDataCutoff(TODAY, TODAY, 10)).isEqualTo(YESTERDAY);
        assertThat(TradingDays.applyStableDataCutoff(TODAY, TODAY, 19)).isEqualTo(TODAY);
        assertThat(TradingDays.applyStableDataCutoff(TODAY, TODAY, 23)).isEqualTo(TODAY);
    }

    @Test
    void stableCutoffKeepsEarlierRequestedDates() {
        LocalDate requested = TODAY.minusDays(5);
        assertThat(TradingDays.applyStableDataCutoff(requested, TODAY, 10)).isEqualTo(requested);
    }

    @Test
    void stableCutoffCapsFutureRequestAtMaxStableDate() {
        assertThat(TradingDays.applyStableDataCutoff(TODAY.plusDays(3), TODAY, 10)).isEqualTo(YESTERDAY);
        assertThat(TradingDays.applyStableDataCutoff(TODAY.plusDays(3), TODAY, 19)).isEqualTo(TODAY);
    }

    @Test
    void stableCutoffNoteOnlyForChangedDate() {
        assertThat(TradingDays.stableCutoffNote("2026-12-11", "2026-12-10"))
                .isEqualTo("当前尚无 2026-12-11 的当日收盘后日频数据，本次分析按前一可用交易日 2026-12-10 的口径执行。");
        assertThat(TradingDays.stableCutoffNote("2026-12-10", "2026-12-10")).isEmpty();
    }

    @Test
    void mostRecentTradingDayFindsLatestNotAfterCandidate() {
        List<LocalDate> descending = List.of(
                LocalDate.of(2026, 12, 11),
                LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 9));

        assertThat(TradingDays.mostRecentTradingDay(LocalDate.of(2026, 12, 11), descending))
                .isEqualTo(Optional.of(LocalDate.of(2026, 12, 11)));
        assertThat(TradingDays.mostRecentTradingDay(LocalDate.of(2026, 12, 12), descending))
                .isEqualTo(Optional.of(LocalDate.of(2026, 12, 11)));
        assertThat(TradingDays.mostRecentTradingDay(LocalDate.of(2026, 12, 10), descending))
                .isEqualTo(Optional.of(LocalDate.of(2026, 12, 10)));
        assertThat(TradingDays.mostRecentTradingDay(LocalDate.of(2026, 12, 8), descending))
                .isEmpty();
    }

    @Test
    void rollbackNoteCarriesRequestedAndEffectiveDate() {
        assertThat(TradingDays.rollbackNote("2026-12-11", "2026-12-10"))
                .isEqualTo("说明: 输入日期 2026-12-11 无可用数据，已切换到最近交易日 2026-12-10");
    }
}
