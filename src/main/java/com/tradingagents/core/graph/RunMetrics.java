package com.tradingagents.core.graph;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单次分析的执行度量（节点耗时 / 真实 token 计量 / 模型元数据）。
 * 由 SaaGraphRunner 闭包持有，节点包装动作与拦截器写入，不进图状态。
 */
public class RunMetrics {

    /** 节点运行期真实解析的模型元数据（报告 model_provider/quick_model/deep_model 列的来源） */
    public record NodeModelInfo(String providerType, String modelName, boolean deep) {}

    private final Map<String, Long> nodeTimings = new ConcurrentHashMap<>();
    private final Map<String, NodeModelInfo> nodeModels = new ConcurrentHashMap<>();
    private final AtomicInteger totalTokens = new AtomicInteger();

    public void recordTiming(String nodeId, long ms) {
        nodeTimings.put(nodeId, ms);
    }

    public void recordModel(String nodeId, NodeModelInfo info) {
        nodeModels.put(nodeId, info);
    }

    public void addTokens(int tokens) {
        totalTokens.addAndGet(tokens);
    }

    public Map<String, Long> nodeTimings() {
        return nodeTimings;
    }

    public Map<String, NodeModelInfo> nodeModels() {
        return nodeModels;
    }

    public int totalTokens() {
        return totalTokens.get();
    }
}
