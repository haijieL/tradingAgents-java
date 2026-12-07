package com.tradingagents.api.controller;

import com.tradingagents.api.AnalysisService;
import com.tradingagents.api.dto.AnalysisRequest;
import com.tradingagents.api.dto.AnalysisResponse;
import com.tradingagents.core.event.GraphEvent;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import io.opentelemetry.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 分析API - 支持同步和SSE流式两种模式
 */
@RestController
@RequestMapping("/api/analysis")
@CrossOrigin(origins = "*")
public class AnalysisController {

    private static final Logger log = LoggerFactory.getLogger(AnalysisController.class);

    private final AnalysisService analysisService;
    /** Boot 4.2 自动装配的 Jackson 3 mapper（ISO 日期默认，与 MVC 消息转换器同源） */
    private final JsonMapper jsonMapper;
    /**
     * taskWrapping：提交时快照 OTel 上下文、执行时挂载——分析 run 的 virtual 线程内
     * DB/仓库 span 归回 POST /api/analysis/stream trace（否则各成噪音 trace）。
     * 同 AdvisorService：ThreadPerTaskExecutor 探针拦不到，须应用层包。
     */
    private final ExecutorService sseExecutor =
            Context.taskWrapping(Executors.newVirtualThreadPerTaskExecutor());

    public AnalysisController(AnalysisService analysisService, JsonMapper jsonMapper) {
        this.analysisService = analysisService;
        this.jsonMapper = jsonMapper;
    }

    /**
     * SSE流式分析 - 实时推送每个Agent的执行进度
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter analyzeStream(@Valid @RequestBody AnalysisRequest request,
                                    HttpServletResponse response) {
        SseEmitter emitter = new SseEmitter(1800_000L); // 30分钟超时(分析全流程约10分钟)
        return stream(response, emitter, "Stream analysis failed for ", request.stockCode(),
                writer -> analysisService.analyzeWithEvents(request, writer));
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
                                   HttpServletResponse response) {
        SseEmitter emitter = new SseEmitter(900_000L);
        return stream(response, emitter, "Resume analysis failed for report id=", id,
                writer -> analysisService.resumeWithEvents(id, writer));
    }

    /**
     * 双端点共用的 SSE 推送骨架：禁代理缓冲 → 异步执行业务 → 逐事件转发 → RESULT 收尾。
     * 业务异常经 completeWithError 传导（图内失败已先转 GRAPH_ERROR/nodeError 带内事件）。
     */
    private SseEmitter stream(HttpServletResponse response, SseEmitter emitter,
                              String errorPrefix, Object errorArg,
                              Function<Consumer<GraphEvent>, AnalysisResponse> work) {
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");
        AtomicBoolean clientGone = new AtomicBoolean();
        emitter.onCompletion(() -> clientGone.set(true));
        emitter.onError(t -> clientGone.set(true));
        emitter.onTimeout(() -> clientGone.set(true));
        Consumer<GraphEvent> writer = sseWriter(emitter, clientGone);
        sseExecutor.submit(() -> {
            try {
                AnalysisResponse result = work.apply(writer);
                trySend(emitter, "RESULT", jsonMapper.writeValueAsString(result), clientGone);
                emitter.complete();
            } catch (Exception e) {
                log.error("{}{}", errorPrefix, errorArg, e);
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }

    /**
     * SSE 事件出口：客户端断连后置闩静默跳过后续发送（服务端继续执行并落库，断点续连不受影响）。
     * 契约不变量：绝不上抛——本 consumer 在图节点动作内被回调，抛异常会被节点包装动作
     * 误判为节点失败转 nodeError 污染图执行。
     */
    private Consumer<GraphEvent> sseWriter(SseEmitter emitter, AtomicBoolean clientGone) {
        return event -> {
            try {
                trySend(emitter, event.type().name(), jsonMapper.writeValueAsString(event), clientGone);
            } catch (Exception e) {
                // 序列化失败同样不得上抛（理论不可达：GraphEvent 全为 String/enum/LocalDateTime）
                log.warn("Failed to serialize SSE event {}", event.type(), e);
            }
        };
    }

    private void trySend(SseEmitter emitter, String name, String json, AtomicBoolean clientGone) {
        if (clientGone.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(name).data(json, MediaType.APPLICATION_JSON));
        } catch (Exception e) {
            if (clientGone.compareAndSet(false, true)) {
                log.warn("SSE client disconnected, stop pushing {} (server-side execution/persistence unaffected)", name);
            }
        }
    }
}
