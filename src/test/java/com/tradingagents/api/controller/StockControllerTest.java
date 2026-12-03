package com.tradingagents.api.controller;

import com.tradingagents.data.service.MarketDataService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StockControllerTest {

    @Mock
    private MarketDataService marketDataService;

    @Test
    void syncDataReturnsPerTimeframeCountsAndTotal() {
        when(marketDataService.syncAllTimeframes("600519", 120))
                .thenReturn(Map.of("daily", 81, "weekly", 69, "monthly", 28));

        Map<String, Object> response = new StockController(marketDataService).syncData("600519", 120);

        assertThat(response)
                .containsEntry("code", "600519")
                .containsEntry("syncedRecords", 178)
                .containsEntry("daily", 81)
                .containsEntry("weekly", 69)
                .containsEntry("monthly", 28);
    }

    @Test
    void syncDataFailsWhenNothingWasSynced() {
        when(marketDataService.syncAllTimeframes("600519", 120))
                .thenReturn(Map.of("daily", 0, "weekly", 0, "monthly", 0));

        StockController controller = new StockController(marketDataService);
        assertThatThrownBy(() -> controller.syncData("600519", 120))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("同步失败");
    }
}
