package com.tradingagents.agent.tools;

import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.tools.registry.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Component;

/**
 * 财联社快讯工具 - 供 LLM 自主调用获取新闻数据
 */
@Component
@ToolCatalog(category = "news")
public class ClsTelegraphTool {

    private static final Logger log = LoggerFactory.getLogger(ClsTelegraphTool.class);

    private final ClsTelegraphProvider clsProvider;

    public ClsTelegraphTool(ClsTelegraphProvider clsProvider) {
        this.clsProvider = clsProvider;
    }

    /**
     * 宏观快讯上下文：近 24 小时全量回看，输出重要快讯全集 + 最新动态 + 总量统计，单次调用取全
     */
    @Tool(description = "获取财联社宏观快讯汇总（回看24小时：重要快讯全集置顶标注【重要】，附最新20条动态与总量统计），用于宏观大势分析，无需翻页。")
    public String getMacroNews() {
        log.info("宏观快讯工具调用");
        String context = clsProvider.buildMacroNewsContext();
        return context != null ? context : "⚠️ 暂无宏观快讯数据（数据源暂不可用）";
    }
}
