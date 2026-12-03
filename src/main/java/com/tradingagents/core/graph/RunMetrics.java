package com.tradingagents.core.graph;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单次分析的执行度量（节点耗时 / token 近似计数）。
 * 原为 AgentState.nodeTimings/totalTokens 字段，按 Phase A 设计移出图状态，
 * 由 SaaGraphRunner 闭包持有、节点包装动作写入。
 */
public class RunMetrics {

    private final Map<String, Long> nodeTimings = new ConcurrentHashMap<>();
    private final AtomicInteger totalTokens = new AtomicInteger();

    public void recordTiming(String nodeId, long ms) {
        nodeTimings.put(nodeId, ms);
    }

    public void addTokens(int tokens) {
        totalTokens.addAndGet(tokens);
    }

    public Map<String, Long> nodeTimings() {
        return nodeTimings;
    }

    public int totalTokens() {
        return totalTokens.get();
    }
}
