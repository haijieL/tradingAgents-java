package com.tradingagents.chat;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.checkpoint.Checkpoint;
import com.alibaba.cloud.ai.graph.serializer.plain_text.jackson.SpringAIJacksonStateSerializer;
import com.tradingagents.api.entity.GraphCheckpoint;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import com.tradingagents.core.graph.DbCheckpointSaver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 对话链持久化上下文冒烟：真实 ReactAgent × DbCheckpointSaver（typed 序列化），
 * 第 2 轮在「全新 saver/agent/模型实例 + 同一份数据行」下进行——等价进程重启语义，
 * 断言第 2 轮的模型 prompt 里出现第 1 轮的用户输入与回答（上下文跨重启接续）。
 * 不碰真模型、不碰真 DB。
 */
@ExtendWith(MockitoExtension.class)
class AdvisorAgentContextPersistenceTest {

    @Mock
    private GraphCheckpointRepository repository;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final Map<String, String> rows = new ConcurrentHashMap<>();

    /**
     * ChatModel mock：固定回答文本 + 捕获每次请求的 Prompt（供上下文断言）。
     * call 与 stream 都要 stub——ReactAgent 的阻塞调用默认也走流式路径（_stream_ 元数据默认 true）。
     */
    private ChatModel fixedReplyModel(String replyText, List<Prompt> capturedPrompts) {
        ChatModel model = mock(ChatModel.class);
        when(model.getOptions()).thenReturn(org.springframework.ai.chat.prompt.ChatOptions.builder().build());
        // 阻塞调用走 call(Prompt)，流式调用走 stream(Prompt)；本测试两种都可能命中，放宽 strictness
        lenient().when(model.call(any(Prompt.class))).thenAnswer(inv -> {
            capturedPrompts.add(inv.getArgument(0));
            return response(replyText);
        });
        lenient().when(model.stream(any(Prompt.class))).thenAnswer(inv -> {
            capturedPrompts.add(inv.getArgument(0));
            return Flux.just(response(replyText));
        });
        return model;
    }

    private ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    private ReactAgent agent(ChatModel model, DbCheckpointSaver saver) {
        return ReactAgent.builder()
                .name("advisor-test")
                .model(model)
                .saver(saver)
                .build();
    }

    private DbCheckpointSaver saver() {
        return DbCheckpointSaver.forTypedState(repository, jsonMapper,
                new SpringAIJacksonStateSerializer(OverAllState::new));
    }

    @Test
    void secondTurnAfterRestartSeesFirstTurnContext() throws Exception {
        when(repository.findById(anyString())).thenAnswer(inv -> {
            String json = rows.get((String) inv.getArgument(0));
            if (json == null) {
                return Optional.empty();
            }
            GraphCheckpoint row = new GraphCheckpoint();
            row.setThreadId((String) inv.getArgument(0));
            row.setCheckpointJson(json);
            return Optional.of(row);
        });
        when(repository.save(any(GraphCheckpoint.class))).thenAnswer(inv -> {
            GraphCheckpoint row = inv.getArgument(0);
            rows.put(row.getThreadId(), row.getCheckpointJson());
            return row;
        });

        String threadId = "chat-9527";

        // —— 第 1 轮（重启前）：模型直接回答，不发起工具 ——
        ReactAgent agent1 = agent(fixedReplyModel("好的，已记录：600036", new CopyOnWriteArrayList<>()),
                saver());
        AssistantMessage reply1 = agent1.call("请记住我的持仓代码是600036",
                RunnableConfig.builder().threadId(threadId).build());
        assertThat(reply1.getText()).contains("600036");
        assertThat(rows).containsKey(threadId);

        // 第 1 轮落库的 checkpoint 状态恢复后必须含 messages（typed 往返保住了类型）
        Checkpoint latest = saver().get(threadId).orElseThrow();
        assertThat(latest.getState()).containsKey("messages");

        // —— 第 2 轮（全新 saver + 全新 agent + 同一份数据行 = 重启语义）：追问 ——
        List<Prompt> prompts2 = new CopyOnWriteArrayList<>();
        ReactAgent agent2 = agent(fixedReplyModel("您刚才说的持仓代码是600036", prompts2), saver());
        AssistantMessage reply2 = agent2.call("我刚才说的持仓代码是什么？",
                RunnableConfig.builder().threadId(threadId).build());
        assertThat(reply2.getText()).isNotBlank();

        // 上下文来自持久化 checkpoint：第 2 轮的 prompt 必须含第 1 轮的用户输入与回答
        assertThat(prompts2).isNotEmpty();
        assertThat(prompts2).anySatisfy(p -> {
            String transcript = p.getInstructions().stream()
                    .map(Message::getText)
                    .map(t -> t == null ? "" : t)
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(transcript).contains("请记住我的持仓代码是600036");
            assertThat(transcript).contains("好的，已记录：600036");
        });
    }
}
