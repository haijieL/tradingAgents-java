package com.tradingagents.tools.registry;

/**
 * 工具执行的预期耗时档位。目前仅作目录元数据，供后续单工具超时预算使用。
 */
public enum TimeoutTier {

    /** 轻量查询/本地计算 */
    FAST(15),

    /** 常规单次外呼 */
    NORMAL(30),

    /** 多次外呼或大批量聚合 */
    SLOW(60);

    private final int seconds;

    TimeoutTier(int seconds) {
        this.seconds = seconds;
    }

    public int seconds() {
        return seconds;
    }
}
