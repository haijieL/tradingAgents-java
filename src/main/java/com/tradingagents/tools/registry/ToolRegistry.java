package com.tradingagents.tools.registry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具花名册：全部可给 Agent 绑定的工具的单一登记处。
 * 注册表只负责「工具如何被发现与按名组装」，不改变工具如何被调用。
 */
@Component
public class ToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);

    private record Entry(ToolSpec spec, ToolCallback callback) {
    }

    private final Map<String, Entry> tools = new ConcurrentHashMap<>();

    /**
     * 登记一个工具。toolId 冲突视为配置错误，抛出阻断启动。
     */
    public void register(ToolSpec spec, ToolCallback callback) {
        var existing = tools.putIfAbsent(spec.toolId(), new Entry(spec, callback));
        if (existing != null) {
            throw new IllegalStateException("工具 ID 冲突: " + spec.toolId()
                    + "（已登记分类 " + existing.spec().category() + "，新登记分类 " + spec.category() + "）");
        }
    }

    public Optional<ToolSpec> resolve(String toolId) {
        var entry = tools.get(toolId);
        return entry == null ? Optional.empty() : Optional.of(entry.spec());
    }

    /**
     * 按 ID 列表取元数据子集；未登记的 ID 记 warn 跳过（绑定配置可能引用尚未实现的工具），不抛异常。
     */
    public List<ToolSpec> resolveAll(Collection<String> toolIds) {
        List<ToolSpec> found = new ArrayList<>();
        for (String id : toolIds) {
            var entry = lookup(id);
            if (entry != null) {
                found.add(entry.spec());
            }
        }
        return found;
    }

    /**
     * 按 ID 列表组装执行体，顺序与入参一致；未登记的 ID 记 warn 跳过。
     */
    public List<ToolCallback> resolveCallbacks(Collection<String> toolIds) {
        List<ToolCallback> found = new ArrayList<>();
        for (String id : toolIds) {
            var entry = lookup(id);
            if (entry != null) {
                found.add(entry.callback());
            }
        }
        return found;
    }

    /** 全量目录，按分类再按 toolId 排序 */
    public List<ToolSpec> catalog() {
        return tools.values().stream()
                .map(Entry::spec)
                .sorted(Comparator.comparing(ToolSpec::category).thenComparing(ToolSpec::toolId))
                .toList();
    }

    public List<String> catalogIds() {
        return catalog().stream().map(ToolSpec::toolId).toList();
    }

    public int size() {
        return tools.size();
    }

    private Entry lookup(String toolId) {
        var entry = tools.get(toolId);
        if (entry == null) {
            log.warn("工具 [{}] 未登记，跳过", toolId);
        }
        return entry;
    }
}
