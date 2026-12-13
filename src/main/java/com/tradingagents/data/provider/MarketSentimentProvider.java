package com.tradingagents.data.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.tradingagents.data.entity.MarketSentimentDaily;
import com.tradingagents.data.repository.MarketSentimentDailyRepository;
import com.tradingagents.data.util.JsonHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 全市场情绪 Provider (涨跌家数 / 板块 / 情绪分级)
 *
 * 数据源: 东方财富 push2 指数成分涨跌统计 (f104上涨/f105下跌/f106平盘)
 * 缓存表: market_sentiment_daily
 *
 * 调用点:
 *  - MarketSentimentController: getLatestSentiment / getRecentSentiment /
 *    syncTodaySentiment / syncSentimentForDate
 */
@Slf4j
@Component
public class MarketSentimentProvider {

    private static final String ADVANCE_URL =
            "https://push2.eastmoney.com/api/qt/ulist.np/get"
                    + "?fltt=2&secids=1.000001,0.399001,0.899050&fields=f104,f105,f106";

    private final MarketSentimentDailyRepository sentimentRepo;
    /** 情绪数据新鲜度阈值（自然日），与 K 线 kline-stale-days 同口径 */
    private final int sentimentStaleDays;

    public MarketSentimentProvider(MarketSentimentDailyRepository sentimentRepo,
                                   @Value("${trading.data.sentiment-stale-days:4}") int sentimentStaleDays) {
        this.sentimentRepo = sentimentRepo;
        this.sentimentStaleDays = sentimentStaleDays;
    }

    // ===== 查询 (MarketSentimentController) =====

    /** 最新一条情绪数据 (可能为 null) */
    public MarketSentimentDaily getLatestSentiment() {
        return sentimentRepo.findFirstByOrderByTradeDateDesc().orElse(null);
    }

    /** 最近 N 天情绪趋势 */
    public List<MarketSentimentDaily> getRecentSentiment(int days) {
        return days <= 10
                ? sentimentRepo.findTop10ByOrderByTradeDateDesc()
                : sentimentRepo.findTop30ByOrderByTradeDateDesc();
    }

    /** 手动触发今日情绪同步 (upsert) */
    public MarketSentimentDaily syncTodaySentiment() {
        return syncSentimentForDate(LocalDate.now());
    }

    /** 同步指定日期的情绪数据 (历史日期为近似补拉，TODO: 接入历史涨跌分布接口) */
    public MarketSentimentDaily syncSentimentForDate(LocalDate date) {
        try {
            Optional<MarketSentimentDaily> existing = sentimentRepo.findByTradeDate(date);
            if (existing.isPresent()) return existing.get();

            int[] advDec = fetchAdvanceDecline();
            if (advDec == null) return null;

            int up = advDec[0];
            int down = advDec[1];
            int flat = advDec[2];

            MarketSentimentDaily daily = new MarketSentimentDaily();
            daily.setTradeDate(date);
            daily.setUpCount(up);
            daily.setDownCount(down);
            daily.setFlatCount(flat);
            daily.setUpDownRatio(down > 0
                    ? BigDecimal.valueOf(up).divide(BigDecimal.valueOf(down), 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO);
            daily.setLimitUpCount(0);  // TODO: 接入涨停池 push2ex getTopicZTPool
            daily.setLimitDownCount(0);
            daily.setSentimentLevel(classify(up, down));
            daily.setConsecutivePanicDays(0);      // TODO: 结合历史连续统计
            daily.setConsecutiveEuphoricDays(0);
            return sentimentRepo.save(daily);
        } catch (Exception e) {
            log.error("syncSentimentForDate failed for {}: {}", date, e.getMessage());
            return null;
        }
    }

    // ===== 内部实现 =====

    /** 库内最新情绪行是否早于新鲜度阈值（自然日） */
    private boolean isStale(MarketSentimentDaily latest) {
        return latest.getTradeDate() != null
                && latest.getTradeDate().isBefore(LocalDate.now().minusDays(sentimentStaleDays));
    }

    /**
     * 拉取全市场涨/跌/平家数 (沪 1.000001 + 深 0.399001 + 北 0.899050)
     * @return {up, down, flat}，接口失败返回 null
     */
    private int[] fetchAdvanceDecline() {
        try {
            JsonNode root = JsonHttpClient.getJson(ADVANCE_URL);
            JsonNode diff = root.path("data").path("diff");
            if (!diff.isArray() || diff.isEmpty()) return null;
            int up = 0, down = 0, flat = 0;
            for (JsonNode idx : diff) {
                up += idx.path("f104").asInt(0);
                down += idx.path("f105").asInt(0);
                flat += idx.path("f106").asInt(0);
            }
            return new int[]{up, down, flat};
        } catch (Exception e) {
            log.warn("fetchAdvanceDecline failed: {}", e.getMessage());
            return null;
        }
    }

    /** 按涨跌比分级 */
    private static String classify(int up, int down) {
        if (up + down <= 0) return "NEUTRAL";
        double ratio = (double) up / Math.max(down, 1);
        if (ratio >= 2.5) return "EUPHORIC";     // 亢奋
        if (ratio >= 1.5) return "WARM";         // 偏暖
        if (ratio <= 0.4) return "PANIC";        // 恐慌
        if (ratio <= 0.8) return "COLD";         // 偏冷
        return "NEUTRAL";
    }

    private static String levelLabel(String level) {
        return switch (level) {
            case "EUPHORIC" -> "亢奋 (涨跌比>=2.5)";
            case "WARM" -> "偏暖";
            case "PANIC" -> "恐慌 (涨跌比<=0.4)";
            case "COLD" -> "偏冷";
            default -> "中性";
        };
    }
}
