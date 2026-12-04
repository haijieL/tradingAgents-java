package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.StateGraph;

import java.util.List;

/**
 * 单图装配产物：未编译的 StateGraph + 阶段注册表。
 * compile 与事件流驱动交给 SaaGraphRunner。
 */
public record SaaPipelineGraph(StateGraph stateGraph, List<StageSpec> stages) {
}
