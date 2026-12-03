package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.tradingagents.api.dto.TradeDecision;
import com.tradingagents.api.entity.PipelineNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 动态流水线节点内核（Phase A）：从 pipeline_node 表读取配置，按 contextType 组装
 * userPrompt（buildUserPrompt 契约不变），ReactAgent 输出按 outputKey 路由表写
 * OverAllState 键（原 handleOutput 路由退役，见 {@link StateKeys}）。
 *
 * 生命周期由编排层（PipelineService 的节点包装动作）驱动：SSE 事件、计时/token
 * 统计、异常→nodeError 均在包装动作内；本类 invoke 失败时真实抛异常（文本节点由
 * ReactAgentNodeFactory 挂 ModelFallbackInterceptor 翻转伪成功语义）。
 */
public class DynamicPipelineAgent {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(DynamicPipelineAgent.class);

    private final PipelineNode config;
    private final ReactAgentNodeFactory agentFactory;

    public DynamicPipelineAgent(PipelineNode config, ReactAgentNodeFactory agentFactory) {
        this.config = config;
        this.agentFactory = agentFactory;
    }

    public String getId() { return config.getNodeKey(); }

    public String getDisplayName() { return config.getDisplayName(); }

    /** 节点输出文本 + 应写入 OverAllState 的键值（按 KeyStrategy 合并） */
    public record ExecutionResult(String output, Map<String, Object> stateWrites) {}

    public ExecutionResult invoke(OverAllState saaState) throws Exception {
        Map<String, Object> data = saaState.data();
        String userPrompt = buildUserPrompt(data);

        ReactAgent agent = agentFactory.create(config);
        Map<String, Object> writes = new LinkedHashMap<>();
        String response;
        if (ReactAgentNodeFactory.isStructuredNode(config)) {
            response = callStructuredWithFallback(agent, userPrompt, data, writes);
        } else {
            response = agent.call(userPrompt).getText();
        }

        writes.put(resolveOutputKey(data), response);
        return new ExecutionResult(response, writes);
    }

    /**
     * 决策节点：优先结构化输出（direction/confidence 写入 state 键），
     * 解析失败降级为纯文本调用（reasoning 文本走 outputKey 路由）。
     */
    private String callStructuredWithFallback(ReactAgent agent, String userPrompt,
                                              Map<String, Object> data, Map<String, Object> writes)
            throws com.alibaba.cloud.ai.graph.exception.GraphRunnerException {
        try {
            TradeDecision decision = agent.callStructured(userPrompt, TradeDecision.class);
            if (decision != null && decision.reasoning() != null && !decision.reasoning().isBlank()) {
                if (decision.direction() != null && !decision.direction().isBlank()) {
                    writes.put(StateKeys.TRADE_DECISION_DIRECTION, decision.direction());
                }
                if (decision.confidence() != null) {
                    writes.put(StateKeys.TRADE_DECISION_CONFIDENCE, decision.confidence());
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

    private String buildUserPrompt(Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("股票：%s（%s）\n\n", StateKeys.str(data, StateKeys.STOCK_NAME),
                StateKeys.str(data, StateKeys.STOCK_CODE)));

        switch (config.getContextType()) {
            case "ANALYST_MARKET" -> {
                appendContext(sb, data, StateKeys.KLINE_CONTEXT, "=== K线数据 ===");
                appendContext(sb, data, StateKeys.TECHNICAL_INDICATORS, "=== 技术指标 ===");
                appendContext(sb, data, StateKeys.VOLUME_PRICE_CONTEXT, "=== 量价数据 ===");
                appendContext(sb, data, StateKeys.FUNDAMENTAL_DATA, "=== 估值参考(PE/PB/市值) ===");
            }
            case "ANALYST_NEWS" -> {
                appendContext(sb, data, StateKeys.NEWS_CONTEXT, "=== 新闻数据 ===");
                sb.append("请使用工具获取最新财联社快讯，结合以上新闻数据进行分析。\n");
            }
            case "ANALYST_SOCIAL" -> {
                appendContext(sb, data, StateKeys.MARKET_SENTIMENT_CONTEXT, "=== 市场情绪 ===");
                appendContext(sb, data, StateKeys.SECTOR_CONTEXT, "=== 板块数据 ===");
                appendContext(sb, data, StateKeys.INDEX_TREND_CONTEXT, "=== 大盘指数走势 ===");
                appendContext(sb, data, StateKeys.KLINE_CONTEXT, "=== K线数据 ===");
                appendContext(sb, data, StateKeys.NEWS_CONTEXT, "=== 新闻数据 ===");
            }
            case "ANALYST_FUNDAMENTAL" -> {
                appendContext(sb, data, StateKeys.FUNDAMENTAL_DATA, "=== 基本面数据 ===");
            }
            case "DEBATE" -> {
                sb.append("=== 四份独立研报 ===\n\n");
                sb.append(analystReports(data));
                String debateHistory = debateHistory(data);
                if (debateHistory != null && !debateHistory.isBlank()) {
                    sb.append("\n=== 对方论点（请逐条反驳） ===\n\n");
                    sb.append(debateHistory);
                }
                appendMemories(sb, data);
            }
            case "DECISION" -> {
                sb.append("=== 四份独立研报 ===\n\n");
                sb.append(analystReports(data));
                String judgeDebateHistory = debateHistory(data);
                if (judgeDebateHistory != null && !judgeDebateHistory.isBlank()) {
                    sb.append("\n=== 多空双方论点 ===\n\n");
                    sb.append(judgeDebateHistory);
                }
                appendMemories(sb, data);
            }
            case "RISK" -> {
                sb.append("=== 辩论裁定 ===\n\n");
                sb.append(orEmpty(StateKeys.str(data, StateKeys.RESEARCH_DECISION)));
                String riskDebateHistory = debateHistory(data);
                if (riskDebateHistory != null && !riskDebateHistory.isBlank()) {
                    sb.append("\n\n=== 多空辩论记录 ===\n\n");
                    sb.append(riskDebateHistory);
                }
                appendContext(sb, data, StateKeys.RISK_DATA, "\n\n=== 风控参考数据 ===");
                appendContext(sb, data, StateKeys.KLINE_CONTEXT, "\n\n=== K线数据 ===");
                appendMemories(sb, data);
            }
            case "CIO" -> {
                sb.append("=== 辩论裁定 ===\n\n");
                sb.append(orEmpty(StateKeys.str(data, StateKeys.RESEARCH_DECISION)));
                sb.append("\n\n=== 风控审查意见 ===\n\n");
                sb.append(orEmpty(StateKeys.str(data, StateKeys.TRADE_DECISION)));
                String cioDebateHistory = debateHistory(data);
                if (cioDebateHistory != null && !cioDebateHistory.isBlank()) {
                    sb.append("\n\n=== 多空辩论记录 ===\n\n");
                    sb.append(cioDebateHistory);
                }
                appendContext(sb, data, StateKeys.FUNDAMENTAL_DATA, "\n\n=== 估值数据 ===");
                appendMemories(sb, data);
            }
            default -> {
                sb.append(analystReports(data));
                String researchDecision = StateKeys.str(data, StateKeys.RESEARCH_DECISION);
                if (researchDecision != null) {
                    sb.append("\n=== 辩论裁定 ===\n").append(researchDecision).append("\n");
                }
                String tradeDecision = StateKeys.str(data, StateKeys.TRADE_DECISION);
                if (tradeDecision != null) {
                    sb.append("\n=== 风控审查 ===\n").append(tradeDecision).append("\n");
                }
                appendMemories(sb, data);
            }
        }

        return sb.toString();
    }

    /** 原 handleOutput 的路由表；未知 contextType 保留原 fallback 链语义（读当前状态判定） */
    private String resolveOutputKey(Map<String, Object> data) {
        return switch (config.getContextType()) {
            case "ANALYST_MARKET" -> StateKeys.MARKET_REPORT;
            case "ANALYST_NEWS" -> StateKeys.NEWS_REPORT;
            case "ANALYST_SOCIAL" -> StateKeys.SOCIAL_REPORT;
            case "ANALYST_FUNDAMENTAL" -> StateKeys.FUNDAMENTAL_REPORT;
            case "DEBATE" -> StateKeys.DEBATE_HISTORY;
            case "DECISION" -> StateKeys.RESEARCH_DECISION;
            case "RISK" -> StateKeys.TRADE_DECISION;
            case "CIO" -> StateKeys.FINAL_DECISION;
            default -> resolveFallbackKey(data);
        };
    }

    private String resolveFallbackKey(Map<String, Object> data) {
        String finalDecision = StateKeys.str(data, StateKeys.FINAL_DECISION);
        String tradeDecision = StateKeys.str(data, StateKeys.TRADE_DECISION);
        String researchDecision = StateKeys.str(data, StateKeys.RESEARCH_DECISION);
        if (finalDecision == null && tradeDecision != null) {
            return StateKeys.FINAL_DECISION;
        } else if (tradeDecision == null && researchDecision != null) {
            return StateKeys.TRADE_DECISION;
        } else if (researchDecision == null) {
            return StateKeys.RESEARCH_DECISION;
        } else {
            return StateKeys.FINAL_DECISION;
        }
    }

    private void appendContext(StringBuilder sb, Map<String, Object> data, String key, String title) {
        Object value = data.get(key);
        if (value != null && !value.toString().isBlank()) {
            sb.append(title).append("\n\n").append(value).append("\n\n");
        }
    }

    private void appendMemories(StringBuilder sb, Map<String, Object> data) {
        String memories = StateKeys.str(data, StateKeys.RECALLED_MEMORIES);
        if (memories != null && !memories.isBlank()) {
            sb.append("\n=== 历史经验记忆（仅供参考） ===\n\n").append(memories).append("\n");
        }
    }

    private String orEmpty(String s) {
        return s != null ? s : "（无）";
    }

    /** 原 AgentState.getAllAnalystReports：分节拼装已产出的研报（键缺失即跳过该节） */
    static String analystReports(Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        String market = StateKeys.str(data, StateKeys.MARKET_REPORT);
        String news = StateKeys.str(data, StateKeys.NEWS_REPORT);
        String social = StateKeys.str(data, StateKeys.SOCIAL_REPORT);
        String fundamental = StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT);
        if (market != null) sb.append("## 技术面分析\n").append(market).append("\n\n");
        if (news != null) sb.append("## 消息面分析\n").append(news).append("\n\n");
        if (social != null) sb.append("## 舆情分析\n").append(social).append("\n\n");
        if (fundamental != null) sb.append("## 基本面分析\n").append(fundamental).append("\n\n");
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static String debateHistory(Map<String, Object> data) {
        Object history = data.get(StateKeys.DEBATE_HISTORY);
        if (history instanceof java.util.List<?> list && !list.isEmpty()) {
            return String.join("\n\n---\n\n", (java.util.List<String>) list);
        }
        return null;
    }
}
