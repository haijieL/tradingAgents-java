package com.tradingagents.chat;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.interceptor.modelfallback.ModelFallbackInterceptor;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.alibaba.cloud.ai.graph.serializer.plain_text.jackson.SpringAIJacksonStateSerializer;
import com.tradingagents.chat.tool.KlineQueryTool;
import com.tradingagents.chat.tool.MemorySearchTool;
import com.tradingagents.chat.tool.NewsQueryTool;
import com.tradingagents.chat.tool.PositionQueryTool;
import com.tradingagents.core.graph.DbCheckpointSaver;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import com.tradingagents.model.ModelClientResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

/**
 * 投研顾问 Agent - 独立对话式 AI 顾问（ReactAgent 内核）
 * 拥有 tool-calling 能力（K线、新闻、记忆、持仓查询）
 * 多轮会话上下文由 DbCheckpointSaver 按 threadId=chat-{sessionId} 持久化（重启可接续），
 * 状态含 Message 对象，序列化走框架 typed serializer（plain JSON 会丢类型）
 * 支持模型热切换：每次会话按最新配置重建轻量 ReactAgent，共享 saver
 */
@Component
public class AdvisorAgent {

    private static final Logger log = LoggerFactory.getLogger(AdvisorAgent.class);

    private static final String SYSTEM_PROMPT = """
            你是一位资深投研顾问，拥有丰富的A股投资经验。你的职责是：
            1. 基于实时数据（K线、新闻、市场情绪）为用户提供投资分析和建议
            2. 回顾历史决策经验，从过去的成功和失败中学习
            3. 对用户的持仓给出客观的评估和调仓建议

            你可以使用以下工具获取实时信息：
            - 查询K线数据和技术指标
            - 搜索财联社金融快讯
            - 搜索历史决策记忆和反思经验
            - 查询当前持仓和盈亏

            回答要求：
            - 客观、数据驱动，不做无根据的预测
            - 明确指出风险，不回避负面信息
            - 如果过去的决策经验中有相关教训，主动引用
            - 使用Markdown格式组织回答，清晰易读
            """;

    /** 单工具单轮调用上限（对应 trading.agent.tool-max-calls），总量上限 */
    private static final int MAX_CALLS_PER_TOOL = 3;
    private static final int MAX_TOTAL_TOOL_CALLS = 20;

    private final ModelClientResolver modelClientResolver;
    private final ToolCallback[] toolCallbacks;

    /** 会话上下文持久化（不过滤、不自动 release；清理由会话删除驱动） */
    private final DbCheckpointSaver saver;

    public AdvisorAgent(ModelClientResolver modelClientResolver,
                        KlineQueryTool klineTool,
                        NewsQueryTool newsTool,
                        MemorySearchTool memoryTool,
                        PositionQueryTool positionTool,
                        GraphCheckpointRepository checkpointRepository,
                        JsonMapper jsonMapper) {
        this.modelClientResolver = modelClientResolver;
        this.toolCallbacks = ToolCallbacks.from(klineTool, newsTool, memoryTool, positionTool);
        this.saver = DbCheckpointSaver.forTypedState(checkpointRepository, jsonMapper,
                new SpringAIJacksonStateSerializer(OverAllState::new));
    }

    /** 会话删除时清行（运行时上下文随会话生命周期） */
    public void releaseSession(Long sessionId) {
        saver.release("chat-" + sessionId);
    }

    /**
     * 处理一轮对话：按最新模型配置重建 ReactAgent，以 threadId=chat-{sessionId} 维持会话上下文。
     * 走 Agent 基类流式门面 token 级产出：AssistantMessage 增量块 + 工具轮边界的 ToolResponseMessage（text=null），
     * 调用方据此下发 delta 事件并只持久化最终答案轮。
     * @param sessionId 会话 id（决定运行时记忆线程）
     * @param userMessage 当前用户输入
     * @return 消息增量流
     */
    public Flux<Message> streamChat(Long sessionId, String userMessage) throws GraphRunnerException {
        ChatModel chatModel = modelClientResolver.resolveChatModel("advisor");

        ReactAgent agent = ReactAgent.builder()
                .name("advisor")
                .model(chatModel)
                .systemPrompt(SYSTEM_PROMPT)
                .tools(toolCallbacks)
                .toolCallLimits(MAX_CALLS_PER_TOOL, MAX_TOTAL_TOOL_CALLS)
                .saver(saver)
                // 流式路径同样有伪成功坑：无拦截器时请求构建异常变 "Exception: ..." 文本下发。
                // 同模型自兜底，首块发出前的错误自动重试，其后如实传播为真实异常
                .interceptors(ModelFallbackInterceptor.builder().addFallbackModel(chatModel).build())
                .build();

        log.info("Advisor streaming for: {}",
                userMessage.substring(0, Math.min(50, userMessage.length())));

        return agent.streamMessages(userMessage,
                RunnableConfig.builder().threadId("chat-" + sessionId).build());
    }
}
