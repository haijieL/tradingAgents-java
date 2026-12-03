package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.StateGraph;

import java.util.List;

/**
 * 单图装配产物：未编译的 StateGraph + 阶段注册表。
 * compile 交给 SaaGraphRunner（A2 职责边界）。
 */
public record SaaPipelineGraph(StateGraph stateGraph, List<StageSpec> stages) {
}
