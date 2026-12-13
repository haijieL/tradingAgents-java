package com.tradingagents.core.graph;

import com.tradingagents.core.event.GraphEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * 工具调用遥测装饰器：包裹节点绑定的 ToolCallback，为每次调用计时、打一行日志、
 * 经本次执行的 {@link GraphRunContext} 发 NODE_TOOL_CALL 事件（run 为 null 时只记日志）。
 * run 由节点构建链显式传入而非 ThreadLocal——工具执行在框架调度线程上
 * （实测 boundedElastic），与绑定通道的节点动作线程不同，线程本地取不到值。
 * 装饰对象每次节点执行随 ReactAgent 重建，run 天然与执行一一对应，无跨运行串台。
 * 工具失败不在此处兜底——工具实现内部自捕获并返回错误文案，此处的异常即真实异常。
 */
final class ToolCallTelemetry implements ToolCallback {

    private static final Logger log = LoggerFactory.getLogger(ToolCallTelemetry.class);

    private final ToolCallback delegate;
    private final String nodeId;
    private final String displayName;
    private final GraphRunContext run;

    ToolCallTelemetry(ToolCallback delegate, String nodeId, String displayName, GraphRunContext run) {
        this.delegate = delegate;
        this.nodeId = nodeId;
        this.displayName = displayName;
        this.run = run;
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
        if (run != null) {
            run.emit(GraphEvent.nodeToolCall(nodeId, displayName + " · " + tool, tool, durationMs, resultChars));
        }
    }
}
