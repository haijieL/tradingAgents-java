package com.tradingagents.core.graph;

import com.tradingagents.core.event.GraphEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * 工具调用遥测装饰器：包裹节点绑定的 ToolCallback，为每次调用计时、打一行日志，
 * 并经 {@link ToolCallChannel} 向本次执行发 NODE_TOOL_CALL 事件（未绑定通道时只记日志）。
 * 工具失败不在此处兜底——工具实现内部自捕获并返回错误文案，此处的异常即真实异常。
 */
final class ToolCallTelemetry implements ToolCallback {

    private static final Logger log = LoggerFactory.getLogger(ToolCallTelemetry.class);

    private final ToolCallback delegate;
    private final String nodeId;

    ToolCallTelemetry(ToolCallback delegate, String nodeId) {
        this.delegate = delegate;
        this.nodeId = nodeId;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        long start = System.currentTimeMillis();
        String result = delegate.call(toolInput);
        record(System.currentTimeMillis() - start, result);
        return result;
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        long start = System.currentTimeMillis();
        String result = delegate.call(toolInput, toolContext);
        record(System.currentTimeMillis() - start, result);
        return result;
    }

    private void record(long durationMs, String result) {
        String tool = delegate.getToolDefinition().name();
        int resultChars = result == null ? 0 : result.length();
        log.info("Tool call [{}] tool={} durationMs={} resultChars={}", nodeId, tool, durationMs, resultChars);
        GraphRunContext run = ToolCallChannel.current();
        if (run != null) {
            run.emit(GraphEvent.nodeToolCall(nodeId, tool, durationMs, resultChars));
        }
    }
}
