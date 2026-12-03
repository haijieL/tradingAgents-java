package com.tradingagents.api.dto;

import com.tradingagents.core.state.AgentState;

import java.time.LocalDateTime;
import java.util.Map;

public record AnalysisResponse(
        Long reportId,
        String stockCode,
        String stockName,
        LocalDateTime analysisTime,
        String marketReport,
        String newsReport,
        String socialReport,
        String fundamentalReport,
        String researchDecision,
        String tradeDecision,
        String riskDebate,
        String finalDecision,
        Map<String, Long> nodeTimings,
        long totalDurationMs,
        int totalTokens
) {
    public static AnalysisResponse from(AgentState state, long totalMs, Long reportId) {
        return new AnalysisResponse(
                reportId,
                state.getStockCode(),
                state.getStockName(),
                state.getAnalysisTime(),
                state.getMarketReport(),
                state.getNewsReport(),
                state.getSocialReport(),
                state.getFundamentalReport(),
                state.getResearchDecision(),
                state.getTradeDecision(),
                state.getRiskDebateHistory(),
                state.getFinalDecision(),
                state.getNodeTimings(),
                totalMs,
                state.getTotalTokens()
        );
    }
}
