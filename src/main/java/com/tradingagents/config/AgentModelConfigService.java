package com.tradingagents.config;

import com.tradingagents.api.entity.AgentConfig;
import com.tradingagents.api.entity.ModelProvider;
import com.tradingagents.api.repository.AgentConfigRepository;
import com.tradingagents.api.service.ModelProviderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent模型配置服务 - 数据库持久化
 *
 * 模型来源解析优先级:
 *   1. Agent专属配置 (providerId非空时生效)
 *   2. 全局默认 (__global__ 行)
 *
 * providerId取值: model_provider表id字符串 (OpenAI兼容API) / 空 (跟随全局)
 */
@Service
public class AgentModelConfigService {

    private static final Logger log = LoggerFactory.getLogger(AgentModelConfigService.class);
    public static final String GLOBAL_AGENT_ID = "__global__";

    public record AgentModelConfig(String agentId, String displayName, String providerId, String modelName) {}

    /** 解析后的提供商信息 */
    public record ResolvedProvider(String providerId, String type, String baseUrl, String apiKey, String defaultModel) {}

    private final AgentConfigRepository agentConfigRepo;
    private final ModelProviderService modelProviderService;

    /** agentId → config (内存缓存，启动时从DB加载) */
    private final Map<String, AgentConfig> configs = new ConcurrentHashMap<>();

    public AgentModelConfigService(AgentConfigRepository agentConfigRepo,
                                    ModelProviderService modelProviderService) {
        this.agentConfigRepo = agentConfigRepo;
        this.modelProviderService = modelProviderService;
        loadFromDb();
    }

    /** 从数据库加载所有配置到内存 */
    private void loadFromDb() {
        List<AgentConfig> dbConfigs = agentConfigRepo.findAll();
        Set<String> defaultAgentIds = defaultAgentMap().keySet();

        for (AgentConfig ac : dbConfigs) {
            configs.put(ac.getAgentId(), ac);
        }

        // 补充DB中缺失的默认agent (首次启动时)
        boolean hasNew = false;
        for (String agentId : defaultAgentIds) {
            if (!configs.containsKey(agentId)) {
                AgentConfig ac = defaultAgentMap().get(agentId);
                agentConfigRepo.save(ac);
                configs.put(agentId, ac);
                hasNew = true;
            }
        }

        // 确保全局默认存在
        if (!configs.containsKey(GLOBAL_AGENT_ID)) {
            AgentConfig global = new AgentConfig();
            global.setAgentId(GLOBAL_AGENT_ID);
            global.setDisplayName("全局默认");
            global.setProviderId("");
            global.setModelName("");
            agentConfigRepo.save(global);
            configs.put(GLOBAL_AGENT_ID, global);
            hasNew = true;
        }

        if (hasNew) {
            log.info("Agent configs initialized/synced from defaults ({} agents)", configs.size());
        }
    }

    private Map<String, AgentConfig> defaultAgentMap() {
        Map<String, AgentConfig> map = new LinkedHashMap<>();
        map.put("market_analyst", makeAgent("market_analyst", "技术面分析师", 1, false));
        map.put("news_analyst", makeAgent("news_analyst", "消息面分析师", 2, false));
        map.put("social_analyst", makeAgent("social_analyst", "情绪面分析师", 3, false));
        map.put("fundamental_analyst", makeAgent("fundamental_analyst", "基本面分析师", 4, false));
        map.put("bull_researcher", makeAgent("bull_researcher", "多头研究员", 5, false));
        map.put("bear_researcher", makeAgent("bear_researcher", "空头研究员", 6, false));
        map.put("research_manager", makeAgent("research_manager", "研究主管", 7, true));
        map.put("trader", makeAgent("trader", "交易员", 8, true));
        map.put("risk_aggressive", makeAgent("risk_aggressive", "激进风控", 9, false));
        map.put("risk_conservative", makeAgent("risk_conservative", "保守风控", 10, false));
        map.put("risk_neutral", makeAgent("risk_neutral", "中性风控", 11, false));
        map.put("risk_manager", makeAgent("risk_manager", "风控主席", 12, true));
        return map;
    }

    private AgentConfig makeAgent(String agentId, String displayName, int order, boolean deep) {
        AgentConfig ac = new AgentConfig();
        ac.setAgentId(agentId);
        ac.setDisplayName(displayName);
        ac.setExecutionOrder(order);
        ac.setDeep(deep);
        ac.setProviderId(""); // 空=跟随全局
        ac.setModelName("");
        return ac;
    }

    // ===== 兼容旧接口 (ModelClientResolver 调用) =====

    public AgentModelConfig getConfig(String agentId) {
        AgentConfig ac = configs.get(agentId);
        if (ac == null) return new AgentModelConfig(agentId, agentId, "", "");
        return new AgentModelConfig(ac.getAgentId(), ac.getDisplayName(),
                nvl(ac.getProviderId()), nvl(ac.getModelName()));
    }

    public List<AgentModelConfig> getAllConfigs() {
        return configs.values().stream()
                .filter(ac -> !GLOBAL_AGENT_ID.equals(ac.getAgentId()))
                .sorted(Comparator.comparingInt(a -> a.getExecutionOrder() != null ? a.getExecutionOrder() : 99))
                .map(ac -> new AgentModelConfig(ac.getAgentId(), ac.getDisplayName(),
                        nvl(ac.getProviderId()), nvl(ac.getModelName())))
                .toList();
    }

    public void setConfig(String agentId, String displayName, String provider, String modelName) {
        AgentConfig ac = configs.computeIfAbsent(agentId, k -> {
            AgentConfig newAc = new AgentConfig();
            newAc.setAgentId(k);
            newAc.setDisplayName(displayName);
            return newAc;
        });
        ac.setProviderId(provider == null ? "" : provider);
        ac.setModelName(modelName == null ? "" : modelName);
        agentConfigRepo.save(ac);
    }

    // ===== 全局默认 =====

    public String getGlobalProvider() {
        AgentConfig global = configs.get(GLOBAL_AGENT_ID);
        return global != null && global.getProviderId() != null ? global.getProviderId() : "";
    }

    public String getGlobalModelName() {
        AgentConfig global = configs.get(GLOBAL_AGENT_ID);
        return global != null && global.getModelName() != null ? global.getModelName() : "";
    }

    public void setGlobalDefault(String provider, String modelName) {
        AgentConfig global = configs.get(GLOBAL_AGENT_ID);
        if (global == null) {
            global = new AgentConfig();
            global.setAgentId(GLOBAL_AGENT_ID);
            global.setDisplayName("全局默认");
            configs.put(GLOBAL_AGENT_ID, global);
        }
        global.setProviderId(provider != null ? provider : "");
        global.setModelName(modelName != null ? modelName : "");
        agentConfigRepo.save(global);
    }

    /**
     * 解析某个agent实际生效的提供商类型 ("openai")
     */
    public String resolveProvider(String agentId) {
        return resolveProviderFull(agentId).type();
    }

    /**
     * 解析某个agent实际生效的模型名
     * 优先级: agent专属modelName > 自定义provider默认模型 > 全局默认modelName > 全局provider默认模型
     */
    public String resolveModelName(String agentId) {
        AgentConfig cfg = configs.get(agentId);
        String agentModelName = (cfg != null && cfg.getModelName() != null) ? cfg.getModelName() : "";
        String agentProviderId = (cfg != null && cfg.getProviderId() != null) ? cfg.getProviderId() : "";

        // 1. agent有专属模型名 → 直接用
        if (!agentModelName.isBlank()) return agentModelName;

        // 2. agent有自定义provider (非空、非全局) → 用该provider的默认模型
        if (!agentProviderId.isBlank()) {
            ResolvedProvider rp = resolveProviderFull(agentId);
            if (rp.defaultModel() != null && !rp.defaultModel().isBlank()) {
                return rp.defaultModel();
            }
        }

        // 3. 跟随全局默认 → 用全局modelName
        String globalModelName = getGlobalModelName();
        if (!globalModelName.isBlank()) return globalModelName;

        // 4. 全局modelName也空 → 用全局provider的默认模型
        ResolvedProvider rp = resolveProviderFull(agentId);
        return rp.defaultModel() != null ? rp.defaultModel() : "";
    }

    /**
     * 解析提供商完整信息 (含baseUrl, apiKey等)
     * 解析失败抛异常（不再静默回退本地地址）
     */
    public ResolvedProvider resolveProviderFull(String agentId) {
        AgentConfig cfg = configs.get(agentId);
        String providerId = (cfg != null && cfg.getProviderId() != null && !cfg.getProviderId().isBlank())
                ? cfg.getProviderId() : getGlobalProvider();

        // 从model_provider表查找
        try {
            Long pid = Long.parseLong(providerId);
            ModelProvider mp = modelProviderService.getById(pid);
            String apiKey = modelProviderService.resolveApiKey(mp);
            return new ResolvedProvider(providerId, mp.getType(), mp.getBaseUrl(), apiKey, mp.getModelName());
        } catch (Exception e) {
            log.error("Failed to resolve provider '{}' for agent [{}]", providerId, agentId, e);
            throw new IllegalStateException(
                    "无法解析模型提供商配置 (providerId='" + providerId + "')，请在「系统设置」中配置模型源", e);
        }
    }

    // ===== 批量更新 =====

    public List<AgentModelConfig> batchUpdate(List<Map<String, String>> items) {
        for (Map<String, String> item : items) {
            String agentId = item.get("agentId");
            if (agentId != null) {
                String providerId = item.getOrDefault("providerId", "");
                String modelName = item.getOrDefault("modelName", "");
                AgentConfig ac = configs.get(agentId);
                if (ac != null) {
                    ac.setProviderId(providerId);
                    ac.setModelName(modelName);
                    agentConfigRepo.save(ac);
                }
            }
        }
        return getAllConfigs();
    }

    private String nvl(String s) {
        return s == null ? "" : s;
    }
}
