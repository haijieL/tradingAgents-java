package com.tradingagents.api.repository;

import com.tradingagents.api.entity.AnalysisReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AnalysisReportRepository extends JpaRepository<AnalysisReport, Long> {

    List<AnalysisReport> findTop50ByOrderByCreatedAtDesc();

    List<AnalysisReport> findByStockCodeOrderByCreatedAtDesc(String stockCode);
}
