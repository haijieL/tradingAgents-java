package com.tradingagents.agent.tools;

import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.tools.registry.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 财联社快讯工具 - 供 LLM 自主调用获取新闻数据
 * 支持分页拉取，每次最多50条
 */
@Component
@ToolCatalog(category = "news")
public class ClsTelegraphTool {

    private static final Logger log = LoggerFactory.getLogger(ClsTelegraphTool.class);
    private static final int MAX_PER_PAGE = 50;

    private final ClsTelegraphProvider clsProvider;

    public ClsTelegraphTool(ClsTelegraphProvider clsProvider) {
        this.clsProvider = clsProvider;
    }

    /**
     * 获取财联社快讯（支持分页）
     * @param page 页码，从1开始
     * @param pageSize 每页条数，最大50
     * @return 快讯列表，格式：时间 | 内容
     */
    @Tool(description = "获取财联社24小时快讯，支持分页。每次最多返回50条。用于获取最新财经新闻做宏观分析。")
    public String fetchTelegraphs(
            @ToolParam(description = "页码，从1开始。第1页是最新的快讯。") int page,
            @ToolParam(description = "每页条数，最大50。建议20-50条。") int pageSize) {

        if (page < 1) page = 1;
        if (pageSize < 1) pageSize = 20;
        if (pageSize > MAX_PER_PAGE) pageSize = MAX_PER_PAGE;

        // 计算偏移量：第1页=0, 第2页=50, 第3页=100...
        int offset = (page - 1) * pageSize;
        int count = offset + pageSize;

        List<ClsTelegraphProvider.TelegraphItem> items = clsProvider.fetchTelegraphs(count);

        // 截取当前页的数据
        List<ClsTelegraphProvider.TelegraphItem> pageItems = items.stream()
                .skip(offset)
                .limit(pageSize)
                .toList();

        if (pageItems.isEmpty()) {
            return "第" + page + "页无数据（共" + items.size() + "条）";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("## 财联社快讯 (第").append(page).append("页，共").append(items.size()).append("条)\n\n");

        for (int i = 0; i < pageItems.size(); i++) {
            var item = pageItems.get(i);
            sb.append(i + 1).append(". ");
            if ("S".equals(item.level())) sb.append("【重要】");
            sb.append("[").append(item.time()).append("] ").append(item.content()).append("\n\n");
        }

        sb.append("---\n");
        sb.append("提示：如需更多快讯，请调用 fetchTelegraphs(page=").append(page + 1).append(", pageSize=").append(pageSize).append(")");

        log.info("CLS tool: page={}, pageSize={}, returned={}/{}", page, pageSize, pageItems.size(), items.size());
        return sb.toString();
    }

    /**
     * 获取快讯总数（用于判断是否需要翻页）
     */
    @Tool(description = "获取财联社24小时快讯总数，用于判断需要拉取几页。")
    public String getTelegraphCount() {
        List<ClsTelegraphProvider.TelegraphItem> items = clsProvider.fetchTelegraphs(1);
        int count = items.size();
        int pages = (count + MAX_PER_PAGE - 1) / MAX_PER_PAGE;
        return "24小时内共" + count + "条快讯，分" + pages + "页（每页50条）。建议拉取前2页即可覆盖主要新闻。";
    }
}
