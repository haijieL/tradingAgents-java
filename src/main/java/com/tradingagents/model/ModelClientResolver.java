package com.tradingagents.model;

import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientAsync;
import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.config.AgentModelConfigService.ResolvedProvider;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.setup.OpenAiSetup;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模型客户端解析器 - 按Agent的最新配置动态构建ChatClient
 *
 * 模型源仅 model_provider 表的 OpenAI 兼容 API（Ollama 已移除）。
 * Spring AI 2.1 起底层为官方 OpenAI SDK (okhttp)，超时/代理经 OpenAiSetup 传入：
 * timeout 承载 LLM 长响应读超时（300s），okhttp 默认不走系统代理。
 */
@Component
public class ModelClientResolver {

    private static final Logger log = LoggerFactory.getLogger(ModelClientResolver.class);

    /** LLM 长响应读超时 */
    private static final Duration LLM_TIMEOUT = Duration.ofSeconds(300);

    private final AgentModelConfigService configService;

    /** 由 spring-boot-starter-opentelemetry 装配（Observation→OTel span→OTLP/Langfuse） */
    private final ObservationRegistry observationRegistry;

    /** 缓存动态创建的OpenAI兼容ChatModel (按providerId:modelName) */
    private final Map<String, ChatModel> dynamicModels = new ConcurrentHashMap<>();

    public ModelClientResolver(AgentModelConfigService configService, ObservationRegistry observationRegistry) {
        this.configService = configService;
        this.observationRegistry = observationRegistry;
    }

    /**
     * 根据agent的最新配置解析ChatClient
     */
    public ChatClient resolve(String agentId) {
        ResolvedProvider rp = configService.resolveProviderFull(agentId);
        String modelName = configService.resolveModelName(agentId);
        boolean hasModel = modelName != null && !modelName.isBlank();

        log.info("Resolve model for [{}]: type={}, providerId={}, model={}", agentId, rp.type(), rp.providerId(),
                hasModel ? modelName : "(默认)");

        String cacheKey = rp.providerId() + ":" + modelName;
        ChatModel chatModel = dynamicModels.computeIfAbsent(cacheKey, k -> createOpenAiModel(rp, modelName));
        ChatClient.Builder builder = ChatClient.builder(chatModel);
        if (hasModel) {
            builder.defaultOptions(OpenAiChatOptions.builder().model(modelName).temperature(0.3));
        }

        return builder.build();
    }

    /**
     * 根据agent的最新配置解析ChatModel（ReactAgent 内核使用）
     * ReactAgent 的 .model() 吃 ChatModel，模型名/温度必须配在 ChatModel 层。
     * 与 resolve() 共用 dynamicModels 缓存（缓存对象本就带 options），clearCache 同时覆盖两者。
     */
    public ChatModel resolveChatModel(String agentId) {
        ResolvedProvider rp = configService.resolveProviderFull(agentId);
        String modelName = configService.resolveModelName(agentId);
        boolean hasModel = modelName != null && !modelName.isBlank();

        log.info("Resolve ChatModel for [{}]: type={}, providerId={}, model={}", agentId, rp.type(), rp.providerId(),
                hasModel ? modelName : "(默认)");

        String cacheKey = rp.providerId() + ":" + modelName;
        return dynamicModels.computeIfAbsent(cacheKey, k -> createOpenAiModel(rp, modelName));
    }

    private ChatModel createOpenAiModel(ResolvedProvider rp, String modelName) {
        try {
            OpenAIClient syncClient = createSyncClient(rp, modelName);
            OpenAIClientAsync asyncClient = createAsyncClient(rp, modelName);

            OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(modelName);
            if (modelName != null && !modelName.isBlank()) {
                options.temperature(0.3);
            }
            return OpenAiChatModel.builder()
                    .openAiClient(syncClient)
                    .openAiClientAsync(asyncClient)
                    .options(options.build())
                    .observationRegistry(observationRegistry)
                    .build();
        } catch (Exception e) {
            log.error("Failed to create OpenAI model for provider '{}'", rp.providerId(), e);
            throw new RuntimeException("Cannot create model for provider: " + rp.providerId(), e);
        }
    }

    private OpenAIClient createSyncClient(ResolvedProvider rp, String modelName) {
        return OpenAiSetup.setupSyncClient(
                rp.baseUrl(), rp.apiKey(), null, null, null, null,
                false, false, modelName, LLM_TIMEOUT, 0, null, null,
                observationRegistry, null, List.of());
    }

    private OpenAIClientAsync createAsyncClient(ResolvedProvider rp, String modelName) {
        return OpenAiSetup.setupAsyncClient(
                rp.baseUrl(), rp.apiKey(), null, null, null, null,
                false, false, modelName, LLM_TIMEOUT, 0, null, null,
                observationRegistry, null, List.of());
    }

    public void clearCache() {
        dynamicModels.clear();
    }

    public void clearCache(String providerId) {
        dynamicModels.entrySet().removeIf(e -> e.getKey().startsWith(providerId + ":"));
    }
}
