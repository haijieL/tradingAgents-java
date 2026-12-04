package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.Builder;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.interceptor.Interceptor;
import com.alibaba.cloud.ai.graph.agent.interceptor.modelfallback.ModelFallbackInterceptor;
import com.tradingagents.agent.tools.ClsTelegraphTool;
import com.tradingagents.api.dto.TradeDecision;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.model.ModelClientResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 集中「pipeline_node 配置 → ReactAgent」的构建逻辑。
 * ReactAgent 是轻对象，每次执行时按最新配置构建——DB 热切换语义不变。
 *
 * 文本节点挂 {@link ModelFallbackInterceptor}（同模型自兜底）翻转 propagateModelErrors
 * （AgentLlmNode 已核实判定），模型异常真实抛出而非 "Exception: ..." 伪成功文本。
 * 框架要求 fallback 模型非空，故以主模型自兜底：持久故障下会多一次同模型重试后再真实抛出。
 * 所有节点再挂 {@link UsageRecordingInterceptor}（链最内层）做真实 token 计量与调用参数日志，
 * 并把本次解析到的模型元数据落 {@link RunMetrics}（报告模型列数据源）。
 */
@Component
public class ReactAgentNodeFactory {

    private static final Logger log = LoggerFactory.getLogger(ReactAgentNodeFactory.class);

    /** 工具调用总量上限（流水线节点单次执行） */
    private static final int MAX_TOTAL_TOOL_CALLS = 10;

    private final ModelClientResolver modelClientResolver;
    private final AgentModelConfigService configService;
    private final ClsTelegraphTool clsTelegraphTool;
    private final int toolMaxCalls;   // 单工具单轮上限

    public ReactAgentNodeFactory(ModelClientResolver modelClientResolver,
                                 AgentModelConfigService configService,
                                 ClsTelegraphTool clsTelegraphTool,
                                 @Value("${trading.agent.tool-max-calls:3}") int toolMaxCalls) {
        this.modelClientResolver = modelClientResolver;
        this.configService = configService;
        this.clsTelegraphTool = clsTelegraphTool;
        this.toolMaxCalls = toolMaxCalls;
    }

    /**
     * 按节点配置构建 ReactAgent（决策节点带结构化输出，见 isStructuredNode；
     * 结构化节点本就 propagateModelErrors=true，只需挂计量拦截器）
     */
    public ReactAgent create(PipelineNode config, RunMetrics metrics) {
        var b = base(config);
        if (isStructuredNode(config)) {
            b.outputType(TradeDecision.class).interceptors(usageRecorder(config, metrics));
        } else {
            // 链序：fallback 在外（最前=最外层），计量在最内层——兜底重试的调用也计入
            b.interceptors(propagateErrors(config), usageRecorder(config, metrics));
        }
        recordModelInfo(config, metrics);
        return b.toolCallLimits(toolMaxCalls, MAX_TOTAL_TOOL_CALLS).build();
    }

    /**
     * 构建纯文本输出的 ReactAgent——结构化解析失败时的降级路径（同样挂 interceptor）
     */
    public ReactAgent createTextOnly(PipelineNode config, RunMetrics metrics) {
        return base(config)
                .interceptors(propagateErrors(config), usageRecorder(config, metrics))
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

    private Interceptor usageRecorder(PipelineNode config, RunMetrics metrics) {
        return new UsageRecordingInterceptor(config.getNodeKey(), metrics);
    }

    /** 运行期模型元数据落度量（解析失败只降级报告列，不阻断节点执行） */
    private void recordModelInfo(PipelineNode config, RunMetrics metrics) {
        if (metrics == null) {
            return;
        }
        try {
            var rp = configService.resolveProviderFull(config.getNodeKey());
            metrics.recordModel(config.getNodeKey(), new RunMetrics.NodeModelInfo(
                    rp.type(), configService.resolveModelName(config.getNodeKey()), isDeepRole(config)));
        } catch (Exception e) {
            log.warn("Model metadata unavailable for [{}]: {}", config.getNodeKey(), e.getMessage());
        }
    }

    /** 决策类节点（决策/交易/风控/最终）= deep，分析/辩论类 = quick（对齐 agent_config.is_deep 语义） */
    static boolean isDeepRole(PipelineNode config) {
        return switch (config.getContextType()) {
            case "DECISION", "TRADER", "RISK", "CIO" -> true;
            default -> false;
        };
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
