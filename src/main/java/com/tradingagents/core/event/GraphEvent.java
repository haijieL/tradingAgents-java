package com.tradingagents.core.event;

import java.time.LocalDateTime;

/**
 * 图执行事件 - 用于SSE实时推送分析进度
 */
public record GraphEvent(
        EventType type,
        String nodeId,
        String nodeName,
        String data,
        LocalDateTime timestamp
) {
    public enum EventType {
        GRAPH_START,        // 分析开始
        MEMORY_RECALL,      // 经验记忆召回
        DATA_WARNING,       // 数据警告 (如K线同步失败)
        NODE_START,         // 节点开始执行
        NODE_TOOL_CALL,     // 节点执行中的单次工具调用 (nodeName=工具ID, data=耗时/返回长度)
        NODE_COMPLETE,      // 节点完成
        NODE_ERROR,         // 节点出错
        PHASE_START,        // 阶段开始 (分析阶段/辩论阶段/决策阶段/风控阶段)
        PHASE_COMPLETE,     // 阶段完成
        GRAPH_COMPLETE,     // 全部完成
        GRAPH_ERROR         // 全局错误
    }

    public static GraphEvent memoryRecall(String stockCode, String memories) {
        return new GraphEvent(EventType.MEMORY_RECALL, null, "经验记忆召回", memories, LocalDateTime.now());
    }

    public static GraphEvent warning(String stockCode, String message) {
        return new GraphEvent(EventType.DATA_WARNING, "DATA_SYNC", "数据警告", message, LocalDateTime.now());
    }

    public static GraphEvent nodeStart(String nodeId, String nodeName) {
        return new GraphEvent(EventType.NODE_START, nodeId, nodeName, null, LocalDateTime.now());
    }

    /** 节点内单次工具调用：nodeId=所属节点, nodeName=「显示名 · 工具ID」行文本, data=耗时/返回长度 JSON */
    public static GraphEvent nodeToolCall(String nodeId, String label, String tool,
                                          long durationMs, int resultChars) {
        String data = "{\"tool\":\"" + tool + "\",\"durationMs\":" + durationMs
                + ",\"resultChars\":" + resultChars + "}";
        return new GraphEvent(EventType.NODE_TOOL_CALL, nodeId, label, data, LocalDateTime.now());
    }

    public static GraphEvent nodeComplete(String nodeId, String nodeName, String output) {
        return new GraphEvent(EventType.NODE_COMPLETE, nodeId, nodeName, output, LocalDateTime.now());
    }

    public static GraphEvent nodeError(String nodeId, String nodeName, String error) {
        return new GraphEvent(EventType.NODE_ERROR, nodeId, nodeName, error, LocalDateTime.now());
    }

    public static GraphEvent phaseStart(String phase) {
        return new GraphEvent(EventType.PHASE_START, null, phase, null, LocalDateTime.now());
    }

    public static GraphEvent phaseComplete(String phase) {
        return new GraphEvent(EventType.PHASE_COMPLETE, null, phase, null, LocalDateTime.now());
    }

    public static GraphEvent graphStart(String stockCode) {
        return new GraphEvent(EventType.GRAPH_START, null, "分析启动", stockCode, LocalDateTime.now());
    }

    public static GraphEvent graphComplete(String summary) {
        return new GraphEvent(EventType.GRAPH_COMPLETE, null, "分析完成", summary, LocalDateTime.now());
    }
}
