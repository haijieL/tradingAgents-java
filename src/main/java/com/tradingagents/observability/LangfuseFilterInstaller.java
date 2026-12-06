package com.tradingagents.observability;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * Langfuse 试点：把内容捕获 filter 挂到容器里所有 ObservationRegistry。
 *
 * Boot 4 不会自动应用 ObservationFilter bean（实测 filter 从未被调用），故用 BeanPostProcessor
 * 在 registry 初始化后显式安装，不依赖 Boot 的装配策略。
 */
@Component
public class LangfuseFilterInstaller implements BeanPostProcessor {

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ObservationRegistry registry) {
            registry.observationConfig().observationFilter(new LangfuseContentObservationFilter());
        }
        return bean;
    }
}
