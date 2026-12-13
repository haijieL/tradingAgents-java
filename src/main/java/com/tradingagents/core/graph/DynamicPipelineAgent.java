package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.tradingagents.api.dto.TradeDecision;
import com.tradingagents.api.entity.PipelineNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 动态流水线节点内核：从 pipeline_node 表读取配置，用户提示词由
 * DB 模板 {@code user_prompt_template} 渲染（{{ }} 定界符，见 {@link PromptTemplates}，
 * ReactAgent 输出按 outputKey 路由表写 OverAllState 键
 * （见 {@link StateKeys}）。
 *
 * 生命周期由编排层（PipelineService 的节点包装动作）驱动：SSE 事件、计时、异常→nodeError
 * 均在包装动作内；真实 token 计量由 {@link UsageRecordingInterceptor}（构建于 agentFactory）
 * 在模型调用层累计。运行期附件 {@link GraphRunContext}（事件出口/度量）随本类进入工厂——
 * 工具遥测需要它，且工具执行在框架调度线程上（与节点动作线程不同），必须显式传引用。
 * 本类 invoke 失败时真实抛异常（文本节点由
 * ReactAgentNodeFactory 挂 ModelFallbackInterceptor 翻转伪成功语义）。
 */
public class DynamicPipelineAgent {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(DynamicPipelineAgent.class);

    private final PipelineNode config;
    private final ReactAgentNodeFactory agentFactory;
    private final GraphRunContext run;

    public DynamicPipelineAgent(PipelineNode config, ReactAgentNodeFactory agentFactory, GraphRunContext run) {
        this.config = config;
        this.agentFactory = agentFactory;
        this.run = run;
    }

    public String getId() { return config.getNodeKey(); }

    public String getDisplayName() { return config.getDisplayName(); }

    /** 节点输出文本 + 应写入 OverAllState 的键值（按 KeyStrategy 合并） */
    public record ExecutionResult(String output, Map<String, Object> stateWrites) {}

    public ExecutionResult invoke(OverAllState saaState) throws Exception {
        Map<String, Object> data = saaState.data();

        String userPrompt = PromptTemplates.render(config.getNodeKey(), config.getUserPromptTemplate(), data);

        ReactAgent agent = agentFactory.create(config, run);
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
        return agentFactory.createTextOnly(config, run).call(userPrompt).getText();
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
}
