package com.tradingagents.data.repository;

import com.tradingagents.data.entity.KlineDaily;
import com.tradingagents.data.entity.KlineId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * 日K线 Repository
 * 调用点: TradingService / ReportController / MarketDataService
 */
public interface KlineDailyRepository extends JpaRepository<KlineDaily, KlineId> {

    long countByCode(String code);

    void deleteByCode(String code);

    /**
     * 取某股票最近 N 条日K线 (按交易日倒序)
     * Hibernate 6 HQL 支持 limit 子句
     */
    @Query("select k from KlineDaily k where k.code = :code order by k.tradeDate desc limit :limit")
    List<KlineDaily> findRecentByCode(@Param("code") String code, @Param("limit") int limit);
}
