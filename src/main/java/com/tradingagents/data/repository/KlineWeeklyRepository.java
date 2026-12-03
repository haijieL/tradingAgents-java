package com.tradingagents.data.repository;

import com.tradingagents.data.entity.KlineId;
import com.tradingagents.data.entity.KlineWeekly;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * 周K线 Repository
 * 调用点: ReportController / MarketDataService
 */
public interface KlineWeeklyRepository extends JpaRepository<KlineWeekly, KlineId> {

    @Query("select k from KlineWeekly k where k.code = :code order by k.tradeDate desc limit :limit")
    List<KlineWeekly> findRecentByCode(@Param("code") String code, @Param("limit") int limit);
}
