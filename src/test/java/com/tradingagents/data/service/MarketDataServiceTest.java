package com.tradingagents.data.service;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.entity.KlineDaily;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.data.repository.KlineDailyRepository;
import com.tradingagents.data.repository.KlineMonthlyRepository;
import com.tradingagents.data.repository.KlineWeeklyRepository;
import com.tradingagents.data.repository.StockInfoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MarketDataServiceTest {

    @Mock
    private StockInfoRepository stockRepo;
    @Mock
    private KlineDailyRepository dailyRepo;
    @Mock
    private KlineWeeklyRepository weeklyRepo;
    @Mock
    private KlineMonthlyRepository monthlyRepo;
    @Mock
    private EastmoneyDataProvider eastmoneyProvider;
    @Mock
    private TencentDataProvider tencentProvider;
    @Mock
    private JdbcTemplate jdbcTemplate;
    @Captor
    private ArgumentCaptor<List<Object[]>> batchArgsCaptor;

    private MarketDataService newService() {
        return newService(4, 0L);
    }

    private MarketDataService newService(int staleDays, long cooldownMs) {
        return new MarketDataService(stockRepo, dailyRepo, weeklyRepo, monthlyRepo,
                eastmoneyProvider, tencentProvider, jdbcTemplate, 0, staleDays, cooldownMs);
    }

    /** 构造 count 条日K线, 最新一条距今 latestDaysBack 天 (findRecentByCode 倒序, 首条即最新) */
    private static List<KlineDaily> klines(int count, int latestDaysBack) {
        LocalDate latest = LocalDate.now().minusDays(latestDaysBack);
        List<KlineDaily> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            KlineDaily k = new KlineDaily();
            k.setCode("600519");
            k.setTradeDate(latest.minusDays(i));
            list.add(k);
        }
        return list;
    }

    private static KlineRecord rec(String date) {
        return new KlineRecord(LocalDate.parse(date),
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                1L, null, null, null, null, null);
    }

    @Test
    void syncAllTimeframesScalesWeeklyAndMonthlyWindows() {
        newService().syncAllTimeframes("600519", 120);

        verify(eastmoneyProvider).fetchKlines("600519", 120, EastmoneyDataProvider.KLT_DAILY);
        verify(eastmoneyProvider).fetchKlines("600519", 480, EastmoneyDataProvider.KLT_WEEKLY);
        verify(eastmoneyProvider).fetchKlines("600519", 960, EastmoneyDataProvider.KLT_MONTHLY);
        verify(tencentProvider).fetchKlineDataBySecid("sh600519", 120, EastmoneyDataProvider.KLT_DAILY);
        verify(tencentProvider).fetchKlineDataBySecid("sh600519", 68, EastmoneyDataProvider.KLT_WEEKLY);
        verify(tencentProvider).fetchKlineDataBySecid("sh600519", 32, EastmoneyDataProvider.KLT_MONTHLY);
        verify(jdbcTemplate, never()).batchUpdate(anyString(), anyList());
    }

    @Test
    void syncFallsBackToTencentAndUpsertsAllTimeframes() {
        when(tencentProvider.fetchKlineDataBySecid(eq("sh600519"), anyInt(), anyInt()))
                .thenReturn(List.of(rec("2026-12-01")));

        Map<String, Integer> counts = newService().syncAllTimeframes("600519", 120);

        assertThat(counts)
                .containsEntry("daily", 1)
                .containsEntry("weekly", 1)
                .containsEntry("monthly", 1);
        for (String table : List.of("kline_daily", "kline_weekly", "kline_monthly")) {
            verify(jdbcTemplate).batchUpdate(contains("INSERT INTO " + table), batchArgsCaptor.capture());
            List<Object[]> args = batchArgsCaptor.getValue();
            assertThat(args).hasSize(1);
            assertThat(args.get(0)).containsExactly(
                    "600519", LocalDate.parse("2026-12-01"),
                    BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                    1L, null, null, null, null, null);
        }
    }

    @Test
    void upsertKeepsExistingValuesWhenNewIsNull() {
        when(eastmoneyProvider.fetchKlines(anyString(), anyInt(), anyInt()))
                .thenReturn(List.of(rec("2026-12-01")));

        newService().syncAllTimeframes("600519", 120);

        verify(tencentProvider, never()).fetchKlineDataBySecid(anyString(), anyInt(), anyInt());
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, times(5)).batchUpdate(sqlCaptor.capture(), anyList());
        assertThat(sqlCaptor.getAllValues()).filteredOn(sql -> sql.contains("INSERT INTO")).allSatisfy(sql -> assertThat(sql)
                .contains("ON CONFLICT (code, trade_date) DO UPDATE")
                .contains("amount = COALESCE(EXCLUDED.amount")
                .contains("change_pct = COALESCE(EXCLUDED.change_pct")
                .contains("amplitude = COALESCE(EXCLUDED.amplitude")
                .contains("change_amt = COALESCE(EXCLUDED.change_amt")
                .contains("turnover = COALESCE(EXCLUDED.turnover"));
    }

    @Test
    void upsertNormalizesNullVolumeToZero() {
        KlineRecord noVolume = new KlineRecord(LocalDate.parse("2026-12-01"),
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                null, null, null, null, null, null);
        when(eastmoneyProvider.fetchKlines(anyString(), anyInt(), anyInt()))
                .thenReturn(List.of(noVolume));

        newService().syncAllTimeframes("600519", 120);

        verify(jdbcTemplate).batchUpdate(contains("kline_daily"), batchArgsCaptor.capture());
        assertThat(batchArgsCaptor.getValue().get(0)[6]).isEqualTo(0L);
    }

    @Test
    void ensureKlineDataSkipsSyncWhenDbSufficientAndFresh() {
        when(dailyRepo.findRecentByCode("600519", 120)).thenReturn(klines(30, 1));

        boolean synced = newService(4, 1800000L).ensureKlineData("600519", 120);

        assertThat(synced).isFalse();
        verify(eastmoneyProvider, never()).fetchKlines(anyString(), anyInt(), anyInt());
    }

    @Test
    void ensureKlineDataSyncsWhenDbEmpty() {
        when(dailyRepo.findRecentByCode("600519", 120)).thenReturn(List.of());

        boolean synced = newService(4, 1800000L).ensureKlineData("600519", 120);

        assertThat(synced).isTrue();
        verify(eastmoneyProvider).fetchKlines("600519", 120, EastmoneyDataProvider.KLT_DAILY);
        verify(eastmoneyProvider).fetchKlines("600519", 480, EastmoneyDataProvider.KLT_WEEKLY);
        verify(eastmoneyProvider).fetchKlines("600519", 960, EastmoneyDataProvider.KLT_MONTHLY);
    }

    @Test
    void ensureKlineDataSyncsWhenDbStale() {
        when(dailyRepo.findRecentByCode("600519", 120)).thenReturn(klines(30, 10));

        boolean synced = newService(4, 1800000L).ensureKlineData("600519", 120);

        assertThat(synced).isTrue();
        verify(eastmoneyProvider, times(3)).fetchKlines(eq("600519"), anyInt(), anyInt());
    }

    @Test
    void ensureKlineDataSyncsWhenInsufficientBars() {
        when(dailyRepo.findRecentByCode("600519", 120)).thenReturn(klines(15, 1));

        boolean synced = newService(4, 1800000L).ensureKlineData("600519", 120);

        assertThat(synced).isTrue();
        verify(eastmoneyProvider, times(3)).fetchKlines(eq("600519"), anyInt(), anyInt());
    }

    @Test
    void ensureKlineDataSkipsRepeatedSyncWithinCooldown() {
        when(dailyRepo.findRecentByCode("600519", 120)).thenReturn(List.of());
        MarketDataService service = newService(4, 1800000L);

        assertThat(service.ensureKlineData("600519", 120)).isTrue();
        assertThat(service.ensureKlineData("600519", 120)).isFalse();
        assertThat(service.ensureKlineData("600519", 120)).isFalse();

        verify(eastmoneyProvider, times(3)).fetchKlines(anyString(), anyInt(), anyInt());
    }

    @Test
    void ensureKlineDataAlwaysSyncsWhenCooldownDisabled() {
        when(dailyRepo.findRecentByCode("600519", 120)).thenReturn(List.of());
        MarketDataService service = newService(4, 0L);

        service.ensureKlineData("600519", 120);
        service.ensureKlineData("600519", 120);

        verify(eastmoneyProvider, times(6)).fetchKlines(anyString(), anyInt(), anyInt());
    }
}
