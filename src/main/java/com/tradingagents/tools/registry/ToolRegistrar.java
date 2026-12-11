package com.tradingagents.tools.registry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

/**
 * 启动扫描：把所有标注 {@link ToolCatalog} 的 Bean 的 {@code @Tool} 方法登记进花名册。
 * toolId 取 {@code @Tool} 方法名，元数据取类级 {@link ToolCatalog}；同一 toolId 重复登记会阻断启动。
 */
@Component
public class ToolRegistrar implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistrar.class);

    private final ApplicationContext context;
    private final ToolRegistry registry;

    public ToolRegistrar(ApplicationContext context, ToolRegistry registry) {
        this.context = context;
        this.registry = registry;
    }

    @Override
    public void afterPropertiesSet() {
        var beans = context.getBeansWithAnnotation(ToolCatalog.class);
        int count = 0;
        for (Object bean : beans.values()) {
            count += registerBean(bean);
        }
        log.info("工具花名册: {} 个 Bean 共登记 {} 个工具 -> {}", beans.size(), count, registry.catalogIds());
    }

    int registerBean(Object bean) {
        Class<?> userClass = ClassUtils.getUserClass(bean.getClass());
        var meta = userClass.getAnnotation(ToolCatalog.class);
        if (meta == null) {
            return 0;
        }
        int before = registry.size();
        for (ToolCallback callback : ToolCallbacks.from(bean)) {
            var definition = callback.getToolDefinition();
            registry.register(new ToolSpec(
                    definition.name(), definition.description(),
                    meta.category(), meta.online(), meta.dataSource(), meta.timeout()), callback);
        }
        return registry.size() - before;
    }
}
