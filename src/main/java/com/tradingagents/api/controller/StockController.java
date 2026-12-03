package com.tradingagents.api.controller;

import com.tradingagents.data.entity.StockInfo;
import com.tradingagents.data.service.MarketDataService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 股票管理API
 */
@RestController
@RequestMapping("/api/stocks")
@CrossOrigin(origins = "*")
public class StockController {

    private final MarketDataService marketDataService;

    public StockController(MarketDataService marketDataService) {
        this.marketDataService = marketDataService;
    }

    @GetMapping
    public List<StockInfo> listStocks() {
        return marketDataService.getAllStocks();
    }

    @PostMapping
    public StockInfo registerStock(@RequestBody Map<String, String> body) {
        String code = body.get("code");
        return marketDataService.registerStock(code);
    }

    @PostMapping("/{code}/sync")
    public Map<String, Object> syncData(@PathVariable String code,
                                         @RequestParam(defaultValue = "120") int days) {
        Map<String, Integer> counts = marketDataService.syncAllTimeframes(code, days);
        int total = counts.get("daily") + counts.get("weekly") + counts.get("monthly");
        if (total == 0) {
            throw new IllegalStateException("K线数据同步失败: 东财与腾讯数据源均未返回数据 (code=" + code + ")");
        }
        return Map.of(
                "code", code,
                "syncedRecords", total,
                "daily", counts.get("daily"),
                "weekly", counts.get("weekly"),
                "monthly", counts.get("monthly"));
    }
}
