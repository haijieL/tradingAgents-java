package com.tradingagents.api.service;

import com.tradingagents.api.entity.ModelProvider;
import com.tradingagents.api.repository.AgentConfigRepository;
import com.tradingagents.api.repository.ModelProviderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 模型提供商管理服务 - CRUD + 引用检查
 */
@Service
public class ModelProviderService {

    private static final Logger log = LoggerFactory.getLogger(ModelProviderService.class);

    private final ModelProviderRepository providerRepo;
    private final AgentConfigRepository agentConfigRepo;
    private final Environment environment;

    public ModelProviderService(ModelProviderRepository providerRepo,
                                 AgentConfigRepository agentConfigRepo,
                                 Environment environment) {
        this.providerRepo = providerRepo;
        this.agentConfigRepo = agentConfigRepo;
        this.environment = environment;
    }

    public List<ModelProvider> getAll() {
        return providerRepo.findAll();
    }

    public ModelProvider getById(Long id) {
        return providerRepo.findById(id)
                .orElseThrow(() -> new RuntimeException("Model provider not found: " + id));
    }

    public ModelProvider create(ModelProvider provider) {
        return providerRepo.save(provider);
    }

    public ModelProvider update(Long id, ModelProvider updated) {
        ModelProvider existing = getById(id);
        existing.setName(updated.getName());
        existing.setType(updated.getType());
        existing.setBaseUrl(updated.getBaseUrl());
        existing.setApiKeyEnvVar(updated.getApiKeyEnvVar());
        existing.setModelName(updated.getModelName());
        return providerRepo.save(existing);
    }

    public void delete(Long id) {
        String providerIdStr = String.valueOf(id);
        // 检查是否有agent在使用此提供商
        long refCount = agentConfigRepo.findAll().stream()
                .filter(ac -> providerIdStr.equals(ac.getProviderId()))
                .count();
        if (refCount > 0) {
            throw new RuntimeException("该模型源正被 " + refCount + " 个Agent使用，请先修改Agent配置");
        }
        providerRepo.deleteById(id);
    }

    /**
     * 解析提供商的实际API Key
     * 多级fallback确保能读到setx设置的用户级环境变量:
     * 1. Spring Environment (application.yml / 系统环境变量)
     * 2. System.getenv (进程级环境变量)
     * 3. Windows注册表 HKCU\Environment (setx用户级)
     * 4. Windows注册表 HKLM\SYSTEM\...\Environment (系统级)
     */
    public String resolveApiKey(ModelProvider provider) {
        if (provider.getApiKeyEnvVar() == null || provider.getApiKeyEnvVar().isBlank()) {
            return null;
        }
        String envVar = provider.getApiKeyEnvVar();

        // 1. Spring Environment
        String key = environment.getProperty(envVar);
        if (key != null && !key.isBlank()) return key;

        // 2. System.getenv
        key = System.getenv(envVar);
        if (key != null && !key.isBlank()) return key;

        // 3+4. Windows注册表 (setx写入HKCU\Environment, 系统变量在HKLM)
        if (isWindows()) {
            key = readWindowsEnvVar(envVar);
            if (key != null && !key.isBlank()) return key;
        }

        log.warn("API Key环境变量 '{}' 未设置 (provider: {})。如果是setx设置的，请重启应用。", envVar, provider.getName());
        return null;
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /**
     * 从Windows注册表读取环境变量 (setx设置的用户级变量)
     * 使用PowerShell而非reg query，因为reg query在bash shell中路径解析有问题
     */
    private String readWindowsEnvVar(String envVar) {
        String[] regPaths = {
                "HKCU:\\Environment",
                "HKLM:\\SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment"
        };
        for (String regPath : regPaths) {
            try {
                String psCmd = "Get-ItemProperty -Path '" + regPath + "' -Name '" + envVar + "' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty '" + envVar + "'";
                ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-Command", psCmd);
                pb.redirectErrorStream(true);
                Process p = pb.start();
                String output = new String(p.getInputStream().readAllBytes()).trim();
                p.waitFor();
                if (!output.isEmpty() && !output.contains("Error")) {
                    return output;
                }
            } catch (Exception e) {
                log.debug("Failed to read env var '{}' from registry path '{}'", envVar, regPath);
            }
        }
        return null;
    }
}
