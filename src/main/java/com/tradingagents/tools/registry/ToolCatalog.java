package com.tradingagents.tools.registry;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 工具花名册登记标记。标注在工具 Bean（类）上，Bean 内每个 {@code @Tool} 方法登记为一个工具，
 * toolId 即 {@code @Tool} 方法名；元数据只用于目录展示与运行期按名组装，不改变工具调用行为。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ToolCatalog {

    /** 工具分类（news/market/assistant/...），目录展示与按类筛选用 */
    String category();

    /** 是否需要外呼数据源（离线降级决策用） */
    boolean online() default true;

    /** 数据自足程度 */
    DataSourceHandling dataSource() default DataSourceHandling.SELF_CONTAINED;

    /** 超时档位 */
    TimeoutTier timeout() default TimeoutTier.NORMAL;
}
