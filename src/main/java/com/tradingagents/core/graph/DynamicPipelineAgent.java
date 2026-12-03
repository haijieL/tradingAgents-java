package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.tradingagents.api.dto.TradeDecision;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.core.node.AgentNode;
import com.tradingagents.core.node.NodeResult;
import com.tradingagents.core.node.NodeType;
import com.tradingagents.core.state.AgentState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 动态流水线 Agent - 从 pipeline_node 表读取配置，按 contextType 注入上下文。
 * 内核为 ReactAgent（构建逻辑集中 在 ReactAgentNodeFactory）。
 */
public class DynamicPipelineAgent implements AgentNode {

    private static final Logger log = LoggerFactory.getLogger(DynamicPipelineAgent.class);

    private final PipelineNode config;
    private final ReactAgentNodeFactory agentFactory;

    public DynamicPipelineAgent(PipelineNode config, ReactAgentNodeFactory agentFactory) {
        this.config = config;
        this.agentFactory = agentFactory;
    }

    @Override
    public String getId() { return config.getNodeKey(); }

    @Override
    public String getDisplayName() { return config.getDisplayName(); }

    @Override
    public NodeType getType() {
        return switch (config.getContextType()) {
            case "ANALYST_MARKET", "ANALYST_NEWS", "ANALYST_SOCIAL", "ANALYST_FUNDAMENTAL" -> NodeType.ANALYST;
            case "TRADER" -> NodeType.TRADER;
            case "RISK" -> NodeType.MANAGER;
            default -> NodeType.MANAGER;
        };
    }

    @Override
    public NodeResult execute(AgentState state) {
        long start = System.currentTimeMillis();
        try {
            String userPrompt = buildUserPrompt(state);

            ReactAgent agent = agentFactory.create(config);
            String response;

            if (ReactAgentNodeFactory.isStructuredNode(config)) {
                response = callStructuredWithFallback(agent, userPrompt, state);
            } else {
                response = agent.call(userPrompt).getText();
            }

            // ReactAgent 在非 propagate 模式下会把模型调用异常吞成 "Exception: ..." 伪成功文本
            // （AgentLlmNode 行为），必须转为失败，避免错误内容污染报告与下游节点
            if (response != null && response.startsWith("Exception: ")) {
                throw new IllegalStateException("Model call failed: " + response);
            }

            handleOutput(state, response);

            long duration = System.currentTimeMillis() - start;
            log.info("PipelineAgent [{}] completed in {}ms", getId(), duration);
            return NodeResult.success(getId(), response, duration, response != null ? response.length() / 2 : 0);
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - start;
            log.error("PipelineAgent [{}] failed after {}ms", getId(), duration, e);
            return NodeResult.failure(getId(), e.getMessage(), duration);
        }
    }

    /**
     * 决策节点：优先结构化输出（direction/confidence 写入 context key），
     * 解析失败降级为纯文本调用（reasoning 文本走原 handleOutput 路由）。
     */
    private String callStructuredWithFallback(ReactAgent agent, String userPrompt, AgentState state)
            throws com.alibaba.cloud.ai.graph.exception.GraphRunnerException {
        try {
            TradeDecision decision = agent.callStructured(userPrompt, TradeDecision.class);
            if (decision != null && decision.reasoning() != null && !decision.reasoning().isBlank()) {
                if (decision.direction() != null && !decision.direction().isBlank()) {
                    state.putContext("trade_decision_direction", decision.direction());
                }
                if (decision.confidence() != null) {
                    state.putContext("trade_decision_confidence", decision.confidence());
                }
                return decision.reasoning();
            }
            log.warn("PipelineAgent [{}] structured output incomplete (reasoning blank), falling back to plain text", getId());
        } catch (Exception e) {
            log.warn("PipelineAgent [{}] structured output failed, falling back to plain text: {}",
                    getId(), e.getMessage());
        }
        return agentFactory.createTextOnly(config).call(userPrompt).getText();
    }

    private String buildUserPrompt(AgentState state) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("股票：%s（%s）\n\n", state.getStockName(), state.getStockCode()));

        switch (config.getContextType()) {
            case "ANALYST_MARKET" -> {
                appendContext(sb, state, "kline_context", "=== K线数据 ===");
                appendContext(sb, state, "technical_indicators", "=== 技术指标 ===");
                appendContext(sb, state, "volume_price_context", "=== 量价数据 ===");
                appendContext(sb, state, "fundamental_data", "=== 估值参考(PE/PB/市值) ===");
            }
            case "ANALYST_NEWS" -> {
                appendContext(sb, state, "news_context", "=== 新闻数据 ===");
                sb.append("请使用工具获取最新财联社快讯，结合以上新闻数据进行分析。\n");
            }
            case "ANALYST_SOCIAL" -> {
                appendContext(sb, state, "market_sentiment_context", "=== 市场情绪 ===");
                appendContext(sb, state, "sector_context", "=== 板块数据 ===");
                appendContext(sb, state, "index_trend_context", "=== 大盘指数走势 ===");
                appendContext(sb, state, "kline_context", "=== K线数据 ===");
                appendContext(sb, state, "news_context", "=== 新闻数据 ===");
            }
            case "ANALYST_FUNDAMENTAL" -> {
                appendContext(sb, state, "fundamental_data", "=== 基本面数据 ===");
            }
            case "DEBATE" -> {
                sb.append("=== 四份独立研报 ===\n\n");
                sb.append(state.getAllAnalystReports());
                String debateHistory = getDebateHistory(state);
                if (debateHistory != null && !debateHistory.isBlank()) {
                    sb.append("\n=== 对方论点（请逐条反驳） ===\n\n");
                    sb.append(debateHistory);
                }
                appendMemories(sb, state);
            }
            case "DECISION" -> {
                sb.append("=== 四份独立研报 ===\n\n");
                sb.append(state.getAllAnalystReports());
                String judgeDebateHistory = getDebateHistory(state);
                if (judgeDebateHistory != null && !judgeDebateHistory.isBlank()) {
                    sb.append("\n=== 多空双方论点 ===\n\n");
                    sb.append(judgeDebateHistory);
                }
                appendMemories(sb, state);
            }
            case "RISK" -> {
                sb.append("=== 辩论裁定 ===\n\n");
                sb.append(orEmpty(state.getResearchDecision()));
                String riskDebateHistory = getDebateHistory(state);
                if (riskDebateHistory != null && !riskDebateHistory.isBlank()) {
                    sb.append("\n\n=== 多空辩论记录 ===\n\n");
                    sb.append(riskDebateHistory);
                }
                appendContext(sb, state, "risk_data", "\n\n=== 风控参考数据 ===");
                appendContext(sb, state, "kline_context", "\n\n=== K线数据 ===");
                appendMemories(sb, state);
            }
            case "CIO" -> {
                sb.append("=== 辩论裁定 ===\n\n");
                sb.append(orEmpty(state.getResearchDecision()));
                sb.append("\n\n=== 风控审查意见 ===\n\n");
                sb.append(orEmpty(state.getTradeDecision()));
                String cioDebateHistory = getDebateHistory(state);
                if (cioDebateHistory != null && !cioDebateHistory.isBlank()) {
                    sb.append("\n\n=== 多空辩论记录 ===\n\n");
                    sb.append(cioDebateHistory);
                }
                appendContext(sb, state, "fundamental_data", "\n\n=== 估值数据 ===");
                appendMemories(sb, state);
            }
            default -> {
                sb.append(state.getAllAnalystReports());
                if (state.getResearchDecision() != null) {
                    sb.append("\n=== 辩论裁定 ===\n").append(state.getResearchDecision()).append("\n");
                }
                if (state.getTradeDecision() != null) {
                    sb.append("\n=== 风控审查 ===\n").append(state.getTradeDecision()).append("\n");
                }
                appendMemories(sb, state);
            }
        }

        return sb.toString();
    }

    private void handleOutput(AgentState state, String output) {
        switch (config.getContextType()) {
            case "ANALYST_MARKET" -> state.setMarketReport(output);
            case "ANALYST_NEWS" -> state.setNewsReport(output);
            case "ANALYST_SOCIAL" -> state.setSocialReport(output);
            case "ANALYST_FUNDAMENTAL" -> state.setFundamentalReport(output);
            case "DEBATE" -> appendDebateHistory(state, output);
            case "DECISION" -> state.setResearchDecision(output);
            case "RISK" -> state.setTradeDecision(output);
            case "CIO" -> state.setFinalDecision(output);
            default -> {
                if (state.getFinalDecision() == null && state.getTradeDecision() != null) {
                    state.setFinalDecision(output);
                } else if (state.getTradeDecision() == null && state.getResearchDecision() != null) {
                    state.setTradeDecision(output);
                } else if (state.getResearchDecision() == null) {
                    state.setResearchDecision(output);
                } else {
                    state.setFinalDecision(output);
                }
            }
        }
    }

    private void appendContext(StringBuilder sb, AgentState state, String key, String title) {
        Object data = state.getContext(key);
        if (data != null && !data.toString().isBlank()) {
            sb.append(title).append("\n\n").append(data).append("\n\n");
        }
    }

    private void appendMemories(StringBuilder sb, AgentState state) {
        String memories = state.getRecalledMemories();
        if (memories != null && !memories.isBlank()) {
            sb.append("\n=== 历史经验记忆（仅供参考） ===\n\n").append(memories).append("\n");
        }
    }

    private String orEmpty(String s) {
        return s != null ? s : "（无）";
    }

    @SuppressWarnings("unchecked")
    private String getDebateHistory(AgentState state) {
        Object history = state.getContext("debate_history");
        if (history instanceof java.util.List<?> list && !list.isEmpty()) {
            return String.join("\n\n---\n\n", (java.util.List<String>) list);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void appendDebateHistory(AgentState state, String output) {
        java.util.List<String> history = state.getContext("debate_history");
        if (history == null) {
            history = new java.util.ArrayList<>();
            state.putContext("debate_history", history);
        }
        history.add("### " + config.getDisplayName() + "\n" + output);
    }
}
