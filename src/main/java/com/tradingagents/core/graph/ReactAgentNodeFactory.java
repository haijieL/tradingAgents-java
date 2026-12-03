package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.Builder;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.interceptor.Interceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.modelfallback.ModelFallbackInterceptor;
import com.tradingagents.agent.tools.ClsTelegraphTool;
import com.tradingagents.api.dto.TradeDecision;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.model.ModelClientResolver;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 集中「pipeline_node 配置 → ReactAgent」的构建逻辑。
 * ReactAgent 是轻对象，每次执行时按最新配置构建——DB 热切换语义不变。
 *
 * 文本节点挂 {@link ModelFallbackInterceptor}（同模型自兜底）翻转 propagateModelErrors
 * （AgentLlmNode 已核实判定），模型异常真实抛出而非 "Exception: ..." 伪成功文本——
 * 伪成功前缀检测随之退役。框架要求 fallback 模型非空，故以主模型自兜底：
 * 持久故障下会多一次同模型重试后再真实抛出。
 */
@Component
public class ReactAgentNodeFactory {

    /** 工具调用总量上限（流水线节点单次执行） */
    private static final int MAX_TOTAL_TOOL_CALLS = 10;

    private final ModelClientResolver modelClientResolver;
    private final ClsTelegraphTool clsTelegraphTool;
    private final int toolMaxCalls;   // 单工具单轮上限

    public ReactAgentNodeFactory(ModelClientResolver modelClientResolver,
                                 ClsTelegraphTool clsTelegraphTool,
                                 @Value("${trading.agent.tool-max-calls:3}") int toolMaxCalls) {
        this.modelClientResolver = modelClientResolver;
        this.clsTelegraphTool = clsTelegraphTool;
        this.toolMaxCalls = toolMaxCalls;
    }

    /**
     * 按节点配置构建 ReactAgent（决策节点带结构化输出，见 isStructuredNode；
     * 结构化节点本就 propagateModelErrors=true，无需挂 interceptor）
     */
    public ReactAgent create(PipelineNode config) {
        var b = base(config);
        if (isStructuredNode(config)) {
            b.outputType(TradeDecision.class);
        } else {
            b.interceptors(propagateErrors(config));
        }
        return b.toolCallLimits(toolMaxCalls, MAX_TOTAL_TOOL_CALLS).build();
    }

    /**
     * 构建纯文本输出的 ReactAgent——结构化解析失败时的降级路径（同样挂 interceptor）
     */
    public ReactAgent createTextOnly(PipelineNode config) {
        return base(config)
                .interceptors(propagateErrors(config))
                .toolCallLimits(toolMaxCalls, MAX_TOTAL_TOOL_CALLS).build();
    }

    private Builder base(PipelineNode config) {
        var b = ReactAgent.builder()
                .name(config.getNodeKey())
                .systemPrompt(config.getSystemPrompt())
                .model(modelClientResolver.resolveChatModel(config.getNodeKey()));

        if ("ANALYST_NEWS".equals(config.getContextType())) {
            b.tools(ToolCallbacks.from(clsTelegraphTool));   // 工具路由与现状一致
        }
        return b;
    }

    private Interceptor propagateErrors(PipelineNode config) {
        return ModelFallbackInterceptor.builder()
                .addFallbackModel(modelClientResolver.resolveChatModel(config.getNodeKey()))
                .build();
    }

    /**
     * 决策节点（交易计划 / 风控 / 最终决策）使用结构化输出，根治方向误判
     */
    public static boolean isStructuredNode(PipelineNode config) {
        return switch (config.getContextType()) {
            case "TRADER", "RISK", "CIO" -> true;
            default -> false;
        };
    }
}
