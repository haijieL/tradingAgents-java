package com.tradingagents.api.controller;

import com.tradingagents.data.entity.MarketSentimentDaily;
import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.data.provider.MarketSentimentProvider;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 市场情绪 & 财联社快讯 API
 */
@RestController
@RequestMapping("/api/market")
@CrossOrigin(origins = "*")
public class MarketSentimentController {

    private final MarketSentimentProvider sentimentProvider;
    private final ClsTelegraphProvider clsProvider;

    public MarketSentimentController(MarketSentimentProvider sentimentProvider,
                                     ClsTelegraphProvider clsProvider) {
        this.sentimentProvider = sentimentProvider;
        this.clsProvider = clsProvider;
    }

    /** 获取最新市场情绪数据 */
    @GetMapping("/sentiment")
    public MarketSentimentDaily getLatestSentiment() {
        return sentimentProvider.getLatestSentiment();
    }

    /** 获取最近N天情绪趋势 */
    @GetMapping("/sentiment/recent")
    public List<MarketSentimentDaily> getRecentSentiment(@RequestParam(defaultValue = "10") int days) {
        return sentimentProvider.getRecentSentiment(days);
    }

    /** 手动触发今日情绪数据同步 */
    @PostMapping("/sentiment/sync")
    public Map<String, Object> syncSentiment() {
        var result = sentimentProvider.syncTodaySentiment();
        if (result != null) {
            return Map.of("success", true, "upCount", result.getUpCount(),
                    "downCount", result.getDownCount(), "level", result.getSentimentLevel());
        }
        return Map.of("success", false, "message", "同步失败，东方财富API可能不可用");
    }

    /** 补拉过去N天的情绪数据 */
    @PostMapping("/sentiment/backfill")
    public Map<String, Object> backfillSentiment(@RequestParam(defaultValue = "7") int days) {
        int synced = 0;
        java.time.LocalDate today = java.time.LocalDate.now();
        for (int i = 1; i <= days; i++) {
            java.time.LocalDate date = today.minusDays(i);
            // 跳过周末
            if (date.getDayOfWeek().getValue() >= 6) continue;
            var result = sentimentProvider.syncSentimentForDate(date);
            if (result != null) synced++;
        }
        return Map.of("success", true, "syncedDays", synced);
    }

    /** 获取财联社最新电报（24 小时滚动流最新 count 条，服务端单次上限 50） */
    @GetMapping("/cls-telegraph")
    public List<ClsTelegraphProvider.TelegraphItem> getClsTelegraph(
            @RequestParam(defaultValue = "50") int count) {
        return clsProvider.fetchTelegraphs(count);
    }
}
