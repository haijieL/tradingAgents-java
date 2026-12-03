package com.tradingagents.data.repository;

import com.tradingagents.data.entity.KlineId;
import com.tradingagents.data.entity.KlineMonthly;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * 月K线 Repository
 * 调用点: ReportController / MarketDataService
 */
public interface KlineMonthlyRepository extends JpaRepository<KlineMonthly, KlineId> {

    @Query("select k from KlineMonthly k where k.code = :code order by k.tradeDate desc limit :limit")
    List<KlineMonthly> findRecentByCode(@Param("code") String code, @Param("limit") int limit);
}
