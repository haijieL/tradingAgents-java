package com.tradingagents.core.graph;

import java.util.List;

/**
 * 阶段规格：pipeline_node 表按 stageOrder 分组 + 类型判定后的纯配置载体。
 * 建图注册表（stageId→屏障节点）与断点续连反查（getResumeStageIndex）共用同一真相源。
 */
public record StageSpec(
        int index,
        String id,
        String phaseName,
        Mode mode,
        List<String> nodeIds,
        int maxRounds) {

    public enum Mode {
        SINGLE,     // 单节点
        SEQUENTIAL, // 多节点顺序执行（当前配置不会产生，保留语义）
        PARALLEL,   // 多节点并行（装配时按模型分组：同模型串行链，异模型组间 fork/join）
        DEBATE      // 对抗辩论（条件边轮转）
    }

    /** 屏障节点 id：入口（phaseStart + 辩论轮次初始化）/ 出口（phaseComplete + 断点回调） */
    public String entryNode() { return id + "__entry"; }

    public String exitNode() { return id + "__exit"; }
}
