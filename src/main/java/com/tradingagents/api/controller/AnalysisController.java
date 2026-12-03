package com.tradingagents.api.controller;

import com.tradingagents.api.AnalysisService;
import com.tradingagents.api.dto.AnalysisRequest;
import com.tradingagents.api.dto.AnalysisResponse;
import com.tradingagents.core.event.GraphEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.validation.Valid;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 分析API - 支持同步和SSE流式两种模式
 */
@RestController
@RequestMapping("/api/analysis")
@CrossOrigin(origins = "*")
public class AnalysisController {

    private static final Logger log = LoggerFactory.getLogger(AnalysisController.class);

    private final AnalysisService analysisService;
    private final ExecutorService sseExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObjectMapper objectMapper;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /**
     * SSE流式分析 - 实时推送每个Agent的执行进度
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter analyzeStream(@Valid @RequestBody AnalysisRequest request,
                                    jakarta.servlet.http.HttpServletResponse response) {
        // 禁止代理层缓冲SSE响应
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");

        SseEmitter emitter = new SseEmitter(1800_000L); // 30分钟超时(分析全流程约10分钟)

        sseExecutor.submit(() -> {
            try {
                AnalysisResponse analysisResponse = analysisService.analyzeWithEvents(request, event -> {
                    try {
                        String json = objectMapper.writeValueAsString(event);
                        emitter.send(SseEmitter.event()
                                .name(event.type().name())
                                .data(json, MediaType.APPLICATION_JSON));
                    } catch (Exception e) {
                        log.warn("Failed to send SSE event", e);
                    }
                });

                // 发送最终结果
                String resultJson = objectMapper.writeValueAsString(analysisResponse);
                emitter.send(SseEmitter.event()
                        .name("RESULT")
                        .data(resultJson, MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (Exception e) {
                log.error("Stream analysis failed for {}", request.stockCode(), e);
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }

    /**
     * 同步分析 - 等待全部完成后返回
     */
    @PostMapping
    public AnalysisResponse analyze(@Valid @RequestBody AnalysisRequest request) {
        return analysisService.analyze(request);
    }

    /**
     * 断点续连 - SSE流式恢复失败的分析
     */
    @PostMapping(value = "/resume/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter resumeStream(@PathVariable Long id,
                                   jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");

        SseEmitter emitter = new SseEmitter(900_000L);

        sseExecutor.submit(() -> {
            try {
                AnalysisResponse analysisResponse = analysisService.resumeWithEvents(id, event -> {
                    try {
                        String json = objectMapper.writeValueAsString(event);
                        emitter.send(SseEmitter.event()
                                .name(event.type().name())
                                .data(json, MediaType.APPLICATION_JSON));
                    } catch (Exception e) {
                        log.warn("Failed to send SSE event during resume", e);
                    }
                });

                String resultJson = objectMapper.writeValueAsString(analysisResponse);
                emitter.send(SseEmitter.event()
                        .name("RESULT")
                        .data(resultJson, MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (Exception e) {
                log.error("Resume analysis failed for report id={}", id, e);
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }
}
