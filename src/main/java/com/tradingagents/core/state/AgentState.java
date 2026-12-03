package com.tradingagents.core.state;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 分析输入载体（Phase A SAA 化后瘦身）：仅承载本次请求的输入（股票、上下文数据、
 * 启用列表）。节点间消息传递已由 SAA OverAllState 键承担（见
 * {@link com.tradingagents.core.graph.StateKeys}），执行度量在 RunMetrics，
 * 运行终态为 state.data()。
 */
public class AgentState {

    // ===== 输入 =====
    private final String stockCode;
    private String stockName;
    private final LocalDateTime analysisTime;
    /** 启用的Agent列表 (null=全部启用) —— 用于建图过滤与快照恢复，不进图状态消费 */
    private volatile List<String> enabledAgents;
    /** 断点恢复带来的历史 token 数（种子值，计入新一次执行的 metrics 总量） */
    private volatile int tokenSeed;

    // ===== 上下文数据（数据准备产物 + 断点恢复的报告键，键名与图状态键一致） =====
    private final Map<String, Object> contextData = new ConcurrentHashMap<>();

    public AgentState(String stockCode) {
        this.stockCode = stockCode;
        this.analysisTime = LocalDateTime.now();
    }

    /** 组装 SAA invoke 的 inputs：图状态输入键 + 上下文数据 */
    public Map<String, Object> toInputs() {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put(com.tradingagents.core.graph.StateKeys.STOCK_CODE, stockCode);
        inputs.put(com.tradingagents.core.graph.StateKeys.STOCK_NAME, stockName);
        inputs.put(com.tradingagents.core.graph.StateKeys.ANALYSIS_TIME, analysisTime);
        if (enabledAgents != null) {
            inputs.put(com.tradingagents.core.graph.StateKeys.ENABLED_AGENTS, enabledAgents);
        }
        inputs.putAll(contextData);
        return inputs;
    }

    // ===== Getters & Setters =====
    public String getStockCode() { return stockCode; }
    public String getStockName() { return stockName; }
    public void setStockName(String stockName) { this.stockName = stockName; }
    public LocalDateTime getAnalysisTime() { return analysisTime; }

    public List<String> getEnabledAgents() { return enabledAgents; }
    public void setEnabledAgents(List<String> enabledAgents) { this.enabledAgents = enabledAgents; }

    public int getTokenSeed() { return tokenSeed; }
    public void setTokenSeed(int tokenSeed) { this.tokenSeed = tokenSeed; }

    public Map<String, Object> getContextData() { return contextData; }

    /** value 为 null 时跳过：ConcurrentHashMap 不允许 null value，且 getContext 对缺失 key 本就返回 null */
    public void putContext(String key, Object value) {
        if (key != null && value != null) {
            contextData.put(key, value);
        }
    }
    @SuppressWarnings("unchecked")
    public <T> T getContext(String key) { return (T) contextData.get(key); }
}
