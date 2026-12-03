package com.tradingagents.api.controller;

import com.tradingagents.data.entity.KlineDaily;
import com.tradingagents.data.entity.KlineMonthly;
import com.tradingagents.data.entity.KlineWeekly;
import com.tradingagents.data.repository.KlineDailyRepository;
import com.tradingagents.data.repository.KlineMonthlyRepository;
import com.tradingagents.data.repository.KlineWeeklyRepository;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * K线数据API (供前端ECharts使用)
 * 支持日线/周线/月线三个级别
 */
@RestController
@RequestMapping("/api/kline")
@CrossOrigin(origins = "*")
public class ReportController {

    private final KlineDailyRepository dailyRepo;
    private final KlineWeeklyRepository weeklyRepo;
    private final KlineMonthlyRepository monthlyRepo;

    public ReportController(KlineDailyRepository dailyRepo,
                            KlineWeeklyRepository weeklyRepo,
                            KlineMonthlyRepository monthlyRepo) {
        this.dailyRepo = dailyRepo;
        this.weeklyRepo = weeklyRepo;
        this.monthlyRepo = monthlyRepo;
    }

    /**
     * 获取K线数据 (ECharts格式)
     * @param stockCode 股票代码
     * @param days 获取条数
     * @param period 级别: daily(默认) / weekly / monthly
     */
    @GetMapping("/{stockCode}")
    public Map<String, Object> getKlineData(
            @PathVariable String stockCode,
            @RequestParam(defaultValue = "60") int days,
            @RequestParam(defaultValue = "daily") String period) {

        List<String> dates;
        List<Object[]> ohlc;
        List<Long> volumes;

        switch (period) {
            case "weekly" -> {
                List<KlineWeekly> klines = weeklyRepo.findRecentByCode(stockCode, days);
                List<KlineWeekly> sorted = klines.stream()
                        .sorted((a, b) -> a.getTradeDate().compareTo(b.getTradeDate()))
                        .toList();
                dates = sorted.stream().map(k -> k.getTradeDate().toString()).collect(Collectors.toList());
                ohlc = sorted.stream().map(k -> new Object[]{k.getOpen(), k.getClose(), k.getLow(), k.getHigh()}).collect(Collectors.toList());
                volumes = sorted.stream().map(KlineWeekly::getVolume).collect(Collectors.toList());
            }
            case "monthly" -> {
                List<KlineMonthly> klines = monthlyRepo.findRecentByCode(stockCode, days);
                List<KlineMonthly> sorted = klines.stream()
                        .sorted((a, b) -> a.getTradeDate().compareTo(b.getTradeDate()))
                        .toList();
                dates = sorted.stream().map(k -> k.getTradeDate().toString()).collect(Collectors.toList());
                ohlc = sorted.stream().map(k -> new Object[]{k.getOpen(), k.getClose(), k.getLow(), k.getHigh()}).collect(Collectors.toList());
                volumes = sorted.stream().map(KlineMonthly::getVolume).collect(Collectors.toList());
            }
            default -> {
                List<KlineDaily> klines = dailyRepo.findRecentByCode(stockCode, days);
                List<KlineDaily> sorted = klines.stream()
                        .sorted((a, b) -> a.getTradeDate().compareTo(b.getTradeDate()))
                        .toList();
                dates = sorted.stream().map(k -> k.getTradeDate().toString()).collect(Collectors.toList());
                ohlc = sorted.stream().map(k -> new Object[]{k.getOpen(), k.getClose(), k.getLow(), k.getHigh()}).collect(Collectors.toList());
                volumes = sorted.stream().map(KlineDaily::getVolume).collect(Collectors.toList());
            }
        }

        return Map.of(
                "stockCode", stockCode,
                "period", period,
                "dates", dates,
                "ohlc", ohlc,
                "volumes", volumes
        );
    }
}
