package com.tradingagents.api.dto;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 结构化交易决策（trader / risk_manager / CIO 决策节点的 outputType）
 * reasoning 承载完整推理文本（写回 state 原报告字段，报告文本契约不变），
 * direction/confidence 写入 state context key 供记忆存储等下游使用。
 */
public record TradeDecision(
        @JsonPropertyDescription("决策方向，必须是以下四个词之一：买入、卖出、持有、观望")
        String direction,

        @JsonPropertyDescription("对该方向的置信度，0到1之间的小数")
        Double confidence,

        @JsonPropertyDescription("完整推理与分析文本，保持原有Markdown研报格式，不得省略内容")
        String reasoning) {
}
