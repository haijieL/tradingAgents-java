package com.tradingagents.data.repository;

import com.tradingagents.data.entity.MarketSentimentDaily;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 市场情绪 Repository
 * 调用点: MarketSentimentProvider
 */
public interface MarketSentimentDailyRepository extends JpaRepository<MarketSentimentDaily, Long> {

    Optional<MarketSentimentDaily> findFirstByOrderByTradeDateDesc();

    List<MarketSentimentDaily> findTop30ByOrderByTradeDateDesc();

    List<MarketSentimentDaily> findTop10ByOrderByTradeDateDesc();

    Optional<MarketSentimentDaily> findByTradeDate(LocalDate tradeDate);
}
