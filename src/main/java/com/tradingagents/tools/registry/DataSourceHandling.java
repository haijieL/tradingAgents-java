package com.tradingagents.tools.registry;

/**
 * 工具的数据自足程度。
 */
public enum DataSourceHandling {

    /** 工具内部自行外呼取全量数据 */
    SELF_CONTAINED,

    /** 本地库优先，缺失时外呼补齐 */
    PARTIAL,

    /** 纯本地计算/查询，不外呼 */
    LOCAL_ONLY
}
