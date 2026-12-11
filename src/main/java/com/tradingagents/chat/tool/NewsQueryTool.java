package com.tradingagents.chat.tool;

import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.tools.registry.ToolCatalog;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ToolCatalog(category = "news")
public class NewsQueryTool {

    private final ClsTelegraphProvider clsProvider;

    public NewsQueryTool(ClsTelegraphProvider clsProvider) {
        this.clsProvider = clsProvider;
    }

    @Tool(description = "搜索财联社金融快讯，按关键词过滤。返回最近的新闻标题和内容摘要")
    public String searchNews(@ToolParam(description = "搜索关键词，如：半导体、新能源、降息") String keyword) {
        try {
            var telegraphs = clsProvider.fetchTelegraphs(50);
            if (telegraphs == null || telegraphs.isEmpty()) {
                return "暂无财联社快讯数据";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("## 财联社快讯（关键词: ").append(keyword).append("）\n\n");
            int count = 0;
            for (var t : telegraphs) {
                String content = t.content() != null ? t.content() : "";
                if (content.contains(keyword)) {
                    String prefix = "S".equals(t.level()) ? "【重要】" : "";
                    sb.append("- [").append(t.time()).append("] ").append(prefix).append(content).append("\n");
                    count++;
                }
            }
            if (count == 0) {
                return "未找到与「" + keyword + "」相关的快讯";
            }
            return sb.toString();
        } catch (Exception e) {
            return "获取快讯失败: " + e.getMessage();
        }
    }
}
