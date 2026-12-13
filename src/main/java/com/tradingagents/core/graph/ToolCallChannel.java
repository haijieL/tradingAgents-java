package com.tradingagents.core.graph;

/**
 * 工具调用遥测通道：把本次执行的运行期附件递给工具装饰器（工具执行体由注册表组装，
 * 构建期拿不到请求级对象）。绑定/读取发生在同一线程——并行分支的节点动作在本分支
 * 线程上完整执行，工具调用在动作调用链内同步发生；必须用普通 ThreadLocal，
 * InheritableThreadLocal 会因 fork 线程池复用线程读到构造线程的残留值而串台。
 */
public final class ToolCallChannel {

    private static final ThreadLocal<GraphRunContext> CURRENT = new ThreadLocal<>();

    private ToolCallChannel() {
    }

    /** 节点包装动作进入时绑定，finally 中 {@link #clear()} */
    public static void bind(GraphRunContext run) {
        CURRENT.set(run);
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** 未绑定（如对话链路的工具）返回 null，装饰器只记日志不发事件 */
    public static GraphRunContext current() {
        return CURRENT.get();
    }
}
