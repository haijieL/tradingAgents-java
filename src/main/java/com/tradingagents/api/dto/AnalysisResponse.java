package com.tradingagents.api.dto;

import com.tradingagents.core.graph.RunMetrics;
import com.tradingagents.core.graph.StateKeys;

import java.time.LocalDateTime;
import java.util.List;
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
    public static AnalysisResponse from(Map<String, Object> data, RunMetrics metrics,
                                        long totalMs, Long reportId, LocalDateTime analysisTime) {
        return new AnalysisResponse(
                reportId,
                StateKeys.str(data, StateKeys.STOCK_CODE),
                StateKeys.str(data, StateKeys.STOCK_NAME),
                analysisTime,
                StateKeys.str(data, StateKeys.MARKET_REPORT),
                StateKeys.str(data, StateKeys.NEWS_REPORT),
                StateKeys.str(data, StateKeys.SOCIAL_REPORT),
                StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT),
                StateKeys.str(data, StateKeys.RESEARCH_DECISION),
                StateKeys.str(data, StateKeys.TRADE_DECISION),
                riskDebateHistory(data),
                StateKeys.str(data, StateKeys.FINAL_DECISION),
                metrics.nodeTimings(),
                totalMs,
                metrics.totalTokens()
        );
    }

    /** 原 AgentState.getDebateHistory：多空论点按轮次格式化（旧快照恢复路径的数据源） */
    public static String bullBearHistory(Map<String, Object> data) {
        List<String> bulls = listArg(data, StateKeys.BULL_ARGUMENTS);
        List<String> bears = listArg(data, StateKeys.BEAR_ARGUMENTS);
        StringBuilder sb = new StringBuilder();
        int rounds = Math.max(bulls.size(), bears.size());
        for (int i = 0; i < rounds; i++) {
            if (i < bulls.size()) sb.append("### 多头观点 (第").append(i + 1).append("轮)\n").append(bulls.get(i)).append("\n\n");
            if (i < bears.size()) sb.append("### 空头观点 (第").append(i + 1).append("轮)\n").append(bears.get(i)).append("\n\n");
        }
        return sb.toString();
    }

    /** 原 AgentState.getRiskDebateHistory：风控三派论点按轮次格式化 */
    public static String riskDebateHistory(Map<String, Object> data) {
        List<String> aggressive = listArg(data, StateKeys.RISK_AGGRESSIVE_ARGS);
        List<String> conservative = listArg(data, StateKeys.RISK_CONSERVATIVE_ARGS);
        List<String> neutral = listArg(data, StateKeys.RISK_NEUTRAL_ARGS);
        StringBuilder sb = new StringBuilder();
        int rounds = Math.max(aggressive.size(), Math.max(conservative.size(), neutral.size()));
        for (int i = 0; i < rounds; i++) {
            if (i < aggressive.size()) sb.append("### 激进派 (第").append(i + 1).append("轮)\n").append(aggressive.get(i)).append("\n\n");
            if (i < conservative.size()) sb.append("### 保守派 (第").append(i + 1).append("轮)\n").append(conservative.get(i)).append("\n\n");
            if (i < neutral.size()) sb.append("### 中性派 (第").append(i + 1).append("轮)\n").append(neutral.get(i)).append("\n\n");
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<String> listArg(Map<String, Object> data, String key) {
        Object v = data.get(key);
        return v instanceof List<?> list ? (List<String>) list : List.of();
    }
}
