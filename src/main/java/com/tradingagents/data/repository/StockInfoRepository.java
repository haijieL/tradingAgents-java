package com.tradingagents.data.repository;

import com.tradingagents.data.entity.StockInfo;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 股票基础信息 Repository
 */
public interface StockInfoRepository extends JpaRepository<StockInfo, String> {
}
