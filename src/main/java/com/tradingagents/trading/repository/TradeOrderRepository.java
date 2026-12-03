package com.tradingagents.trading.repository;

import com.tradingagents.trading.entity.TradeOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TradeOrderRepository extends JpaRepository<TradeOrder, Long> {
    List<TradeOrder> findByAccountIdOrderByCreatedAtDesc(Long accountId);
    List<TradeOrder> findByAccountIdAndStockCodeOrderByCreatedAtDesc(Long accountId, String stockCode);
}
