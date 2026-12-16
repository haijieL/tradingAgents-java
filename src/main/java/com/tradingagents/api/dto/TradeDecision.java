package com.tradingagents.api.dto;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 结构化交易决策（trader / risk_manager / CIO 决策节点的 outputType）
 * report 承载面向用户的研报正文（写回 state 原报告字段，报告文本契约不变），
 * direction/confidence 写入 state context key 供记忆存储等下游使用。
 */
public record TradeDecision(
        @JsonPropertyDescription("决策方向，必须是以下四个词之一：买入、卖出、持有、观望")
        String direction,

        @JsonPropertyDescription("对该方向的置信度，0到1之间的小数")
        Double confidence,

        @JsonPropertyDescription("面向用户的最终研报正文，简体中文 Markdown，必须完整包含系统提示「输出格式」要求的全部章节标题与内容，不得省略、不得写思考过程、不得使用英文")
        String report) {
}
