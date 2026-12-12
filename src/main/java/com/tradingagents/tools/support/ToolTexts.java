package com.tradingagents.tools.support;

/**
 * 工具文本约定：工具失败不抛异常，统一返回「❌ 功能名失败: 原因」可读文本交给模型。
 */
public final class ToolTexts {

    private ToolTexts() {
    }

    public static String failure(String feature, String reason) {
        String cause = reason == null || reason.isBlank() ? "未知原因" : reason;
        return "❌ " + feature + "失败: " + cause;
    }
}
