package com.tradingagents.api.controller;

import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.config.AgentModelConfigService.AgentModelConfig;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Agent模型配置API
 */
@RestController
@RequestMapping("/api/agent-config")
@CrossOrigin(origins = "*")
public class AgentConfigController {

    private final AgentModelConfigService configService;

    public AgentConfigController(AgentModelConfigService configService) {
        this.configService = configService;
    }

    /** 获取所有Agent的模型配置 */
    @GetMapping
    public List<AgentModelConfig> getAll() {
        return configService.getAllConfigs();
    }

    /** 获取全局默认模型 */
    @GetMapping("/global-default")
    public Map<String, String> getGlobalDefault() {
        return Map.of(
                "providerId", configService.getGlobalProvider(),
                "modelName", configService.getGlobalModelName()
        );
    }

    /** 设置全局默认模型 */
    @PutMapping("/global-default")
    public Map<String, String> setGlobalDefault(@RequestBody Map<String, String> body) {
        configService.setGlobalDefault(
                body.getOrDefault("providerId", ""),
                body.getOrDefault("modelName", "")
        );
        return getGlobalDefault();
    }

    /** 更新单个Agent的模型配置 */
    @PutMapping("/{agentId}")
    public AgentModelConfig update(@PathVariable String agentId, @RequestBody Map<String, String> body) {
        String providerId = body.getOrDefault("providerId", "");
        String modelName = body.getOrDefault("modelName", "");
        AgentModelConfig existing = configService.getConfig(agentId);
        String displayName = existing != null ? existing.displayName() : agentId;
        configService.setConfig(agentId, displayName, providerId, modelName);
        return configService.getConfig(agentId);
    }

    /** 批量更新 */
    @PutMapping("/batch")
    public List<AgentModelConfig> batchUpdate(@RequestBody List<Map<String, String>> items) {
        for (Map<String, String> item : items) {
            String agentId = item.get("agentId");
            if (agentId != null) {
                String providerId = item.getOrDefault("providerId", "");
                String modelName = item.getOrDefault("modelName", "");
                AgentModelConfig existing = configService.getConfig(agentId);
                String displayName = existing != null ? existing.displayName() : agentId;
                configService.setConfig(agentId, displayName, providerId, modelName);
            }
        }
        return configService.getAllConfigs();
    }
}
