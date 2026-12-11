package com.tradingagents.tools.registry;

/**
 * 花名册中的工具元数据条目（不含执行体）。toolId 即 {@code @Tool} 方法名，是上游引用的稳定契约。
 */
public record ToolSpec(
        String toolId,
        String description,
        String category,
        boolean online,
        DataSourceHandling dataSourceHandling,
        TimeoutTier timeoutTier) {
}
