package com.tradingagents.chat;

import com.tradingagents.chat.entity.ChatMessage;
import com.tradingagents.chat.entity.ChatSession;
import com.tradingagents.chat.repository.ChatMessageRepository;
import com.tradingagents.chat.repository.ChatSessionRepository;
import io.opentelemetry.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class AdvisorService {

    private static final Logger log = LoggerFactory.getLogger(AdvisorService.class);

    private final ChatSessionRepository sessionRepo;
    private final ChatMessageRepository messageRepo;
    private final AdvisorAgent advisorAgent;
    private final JsonMapper jsonMapper;
    /**
     * taskWrapping：提交时快照 OTel 上下文、执行时挂载——virtual 线程内的 DB/仓库 span
     * 归回发起请求的 trace（Langfuse 按 traceId 建档，否则每条 SQL 各成一条噪音 trace）。
     * ThreadPerTaskExecutor 不被 javaagent executors 探针拦截，必须应用层自己包。
     */
    private final ExecutorService executor =
            Context.taskWrapping(Executors.newVirtualThreadPerTaskExecutor());

    public AdvisorService(ChatSessionRepository sessionRepo,
                          ChatMessageRepository messageRepo,
                          AdvisorAgent advisorAgent,
                          JsonMapper jsonMapper) {
        this.sessionRepo = sessionRepo;
        this.messageRepo = messageRepo;
        this.advisorAgent = advisorAgent;
        this.jsonMapper = jsonMapper;
    }

    public ChatSession createSession(String title) {
        ChatSession session = new ChatSession();
        session.setTitle(title != null ? title : "新对话");
        return sessionRepo.save(session);
    }

    public List<ChatSession> listSessions() {
        return sessionRepo.findAllByOrderByUpdatedAtDesc();
    }

    public List<ChatMessage> getHistory(Long sessionId) {
        return messageRepo.findBySessionIdOrderByCreatedAtAsc(sessionId);
    }

    @Transactional
    public void deleteSession(Long sessionId) {
        advisorAgent.releaseSession(sessionId);
        sessionRepo.deleteById(sessionId);
    }

    /**
     * 处理用户消息并通过 SSE 流式返回 AI 响应
     * AdvisorAgent 走 ReactAgent 流式门面，每个增量块即时下发 delta 事件
     * （JSON 封装，保空白保换行）；工具轮过渡文本同样实时下发，
     * 持久化内容只保留最终答案轮（ToolResponseMessage 重置累积器）。
     * 前端按未知事件名兜底协议渲染 delta（ChatView 已实现，零改动）。
     * 客户端断连：emitter 异步回调置 clientGone（比 send 抛错更及时），循环检查到后
     * break 并 close 流取消上游订阅，尽早释放 threadId 执行锁；未完成的回答不落库。
     */
    public SseEmitter sendMessage(Long sessionId, String userContent) {
        SseEmitter emitter = new SseEmitter(300_000L); // 5 min timeout
        AtomicBoolean clientGone = new AtomicBoolean(false);
        emitter.onCompletion(() -> clientGone.set(true));
        emitter.onError(t -> clientGone.set(true));
        emitter.onTimeout(() -> clientGone.set(true));

        // Save user message
        ChatMessage userMsg = new ChatMessage();
        userMsg.setSessionId(sessionId);
        userMsg.setRole("user");
        userMsg.setContent(userContent);
        messageRepo.save(userMsg);

        // Execute in background thread
        executor.submit(() -> {
            try {
                emitter.send(SseEmitter.event().name("start").data("{\"status\":\"thinking\"}"));

                StringBuilder lastRound = new StringBuilder();
                boolean disconnected = false;
                // try-with-resources：退出时 close() 取消上游 Flux（toIterable 裸迭代不会取消）
                try (java.util.stream.Stream<Message> stream =
                             advisorAgent.streamChat(sessionId, userContent).toStream()) {
                    java.util.Iterator<Message> it = stream.iterator();
                    while (it.hasNext()) {
                        if (clientGone.get()) {
                            disconnected = true;
                            break;
                        }
                        Message msg = it.next();
                        if (msg instanceof AssistantMessage am) {
                            String text = am.getText();
                            if (text == null || text.isEmpty()) {
                                continue;   // 收尾块等空增量，忽略，不得视为工具轮边界
                            }
                            lastRound.append(text);
                            emitter.send(SseEmitter.event().name("delta").data(
                                    jsonMapper.writeValueAsString(Map.of("type", "message", "content", text))));
                        } else {
                            lastRound.setLength(0);   // ToolResponseMessage = 工具轮边界
                        }
                    }
                }

                if (disconnected) {
                    log.info("Chat client disconnected for session {}, stream cancelled ({} chars streamed)",
                            sessionId, lastRound.length());
                    emitter.complete();
                    return;
                }

                String response = lastRound.toString();
                log.info("Advisor stream completed for session {} ({} chars)", sessionId, response.length());

                // Save assistant message
                ChatMessage assistantMsg = new ChatMessage();
                assistantMsg.setSessionId(sessionId);
                assistantMsg.setRole("assistant");
                assistantMsg.setContent(response);
                messageRepo.save(assistantMsg);

                // Update session timestamp
                sessionRepo.findById(sessionId).ifPresent(s -> {
                    sessionRepo.save(s); // triggers updatedAt
                });

                // 全量 message 事件退役：内容已由 delta 增量送达，再发会重复渲染
                emitter.send(SseEmitter.event().name("done").data("{\"status\":\"complete\"}"));
                emitter.complete();

            } catch (Exception e) {
                log.error("Chat failed for session {}", sessionId, e);
                try {
                    emitter.send(SseEmitter.event().name("error").data(e.getMessage()));
                    emitter.complete();
                } catch (IOException ex) {
                    emitter.completeWithError(ex);
                }
            }
        });

        return emitter;
    }
}
