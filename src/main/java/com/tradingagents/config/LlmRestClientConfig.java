package com.tradingagents.config;

import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * LLM 相关 HTTP 客户端全局定制
 *
 * - 使用 JdkClientHttpRequestFactory 规避系统代理（JDK HttpClient 默认不读系统代理）
 * - 300s 读超时，适配 LLM 长响应
 * 注：Spring AI 2.1 起 OpenAiChatModel 底层为官方 OpenAI SDK (okhttp)，
 * 其超时/代理经 ModelClientResolver 的 OpenAiSetup 参数传入；
 * 本配置作用于 Spring 管理的 RestClient.Builder bean。
 */
@Configuration
public class LlmRestClientConfig {

    @Bean
    public RestClientCustomizer llmRestClientCustomizer() {
        return restClientBuilder -> {
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();
            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(Duration.ofSeconds(300));
            restClientBuilder.requestFactory(factory);
        };
    }
}
