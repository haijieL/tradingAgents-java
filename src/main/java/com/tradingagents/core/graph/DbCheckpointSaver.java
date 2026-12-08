package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver;
import com.alibaba.cloud.ai.graph.checkpoint.Checkpoint;
import com.alibaba.cloud.ai.graph.serializer.StateSerializer;
import com.tradingagents.api.entity.GraphCheckpoint;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 通用 DB checkpoint saver：SAA 图执行的 checkpoint 按线程单行 upsert 持久化。
 * thread_id 由调用方按域约定（如分析 {@code analysis-{reportId}}、对话 {@code chat-{sessionId}}），
 * 任何 SAA 图可注入自己的实例——分析流水线与 ReactAgent 对话链互不干扰（thread_id 隔离）。
 *
 * <p>语义：
 * <ul>
 *   <li><b>不过滤</b>：默认存储框架每次 {@code put} 的 checkpoint（每节点转换后一次，含 START
 *       前一份）；需要边界语义的图用 {@link #forStageBoundaries} 构造。</li>
 *   <li><b>不自动 release</b>：清理时机由调用方决定——分析 runner 在成功路径显式 release
 *       （失败保留正是续跑所需）；长生命周期会话保留到会话删除。</li>
 *   <li><b>catch-all 降级</b>：saver 异常沿框架 addCheckpoint 一路上抛会使整图失败，本实现
 *       全方法 log.warn 不外抛——持久化是增强能力，不能拖垮主流程。</li>
 * </ul>
 *
 * <p>状态序列化二选一：plain 模式（默认）状态为标量/集合，JSON = 外包 id/nodeId/nextNodeId 的
 * {@link Checkpoint#stateForStorage()}（v1 版本化格式），Jackson 3 {@link JsonMapper} java.time
 * 内建（LocalDateTime 落库即 ISO 字符串，恢复后按文本消费）；typed 模式
 * （{@link #forTypedState}）状态含 Message 等对象——必须走框架 {@link StateSerializer} 的
 * 版本化字节往返（多态类型 + Message handler），plain JSON 往返会把 Message 退化成 Map，
 * 恢复后下一轮 prompt 构建即断。
 */
public class DbCheckpointSaver implements BaseCheckpointSaver {

    private static final Logger log = LoggerFactory.getLogger(DbCheckpointSaver.class);

    private final GraphCheckpointRepository repository;
    private final JsonMapper jsonMapper;
    /** 只存储这些节点 id 的 checkpoint；null/空 = 全部存储 */
    private final Set<String> storedNodeIds;
    /** typed 模式的状态序列化器；null = plain JSON */
    private final StateSerializer stateSerializer;

    public DbCheckpointSaver(GraphCheckpointRepository repository, JsonMapper jsonMapper) {
        this(repository, jsonMapper, null, null);
    }

    public DbCheckpointSaver(GraphCheckpointRepository repository, JsonMapper jsonMapper,
                             Collection<String> storedNodeIds) {
        this(repository, jsonMapper, storedNodeIds, null);
    }

    private DbCheckpointSaver(GraphCheckpointRepository repository, JsonMapper jsonMapper,
                              Collection<String> storedNodeIds, StateSerializer stateSerializer) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
        this.storedNodeIds = storedNodeIds == null ? null : Set.copyOf(storedNodeIds);
        this.stateSerializer = stateSerializer;
    }

    /**
     * 分析流水线构造：只存储阶段出口屏障（{@code stage_N__exit}）的 checkpoint——崩溃续跑必须
     * 从阶段边界起步，存中间节点会在恢复时跳过该阶段的 PHASE_START 且前端阶段进度错乱。
     */
    public static DbCheckpointSaver forStageBoundaries(GraphCheckpointRepository repository,
                                                       JsonMapper jsonMapper,
                                                       Collection<StageSpec> specs) {
        return new DbCheckpointSaver(repository, jsonMapper, specs.stream()
                .map(StageSpec::exitNode).collect(Collectors.toUnmodifiableSet()), null);
    }

    /**
     * 有类型状态图构造（对话链等）：状态含 Message 等对象，序列化走框架
     * {@link StateSerializer}（建议 {@code SpringAIJacksonStateSerializer}）；
     * 不过滤、不自动 release——清理由会话删除驱动。
     */
    public static DbCheckpointSaver forTypedState(GraphCheckpointRepository repository,
                                                  JsonMapper jsonMapper,
                                                  StateSerializer stateSerializer) {
        return new DbCheckpointSaver(repository, jsonMapper, null, stateSerializer);
    }

    // ===== 框架回调（RunnableConfig 视角）=====

    @Override
    public Collection<Checkpoint> list(RunnableConfig config) {
        return get(config).map(List::of).orElseGet(List::of);
    }

    @Override
    public Optional<Checkpoint> get(RunnableConfig config) {
        return get(config.threadId().orElse(THREAD_ID_DEFAULT));
    }

    @Override
    public RunnableConfig put(RunnableConfig config, Checkpoint checkpoint) {
        put(config.threadId().orElse(THREAD_ID_DEFAULT), checkpoint);
        return config;
    }

    @Override
    public Tag release(RunnableConfig config) {
        return release(config.threadId().orElse(THREAD_ID_DEFAULT));
    }

    // ===== 业务视角（threadId 直用；双轨判定 / 成功清理 / 会话删除）=====

    public Optional<Checkpoint> get(String threadId) {
        try {
            return repository.findById(threadId).map(row -> {
                try {
                    return parseCheckpoint(row.getCheckpointJson());
                } catch (IOException | ClassNotFoundException e) {
                    throw new IllegalStateException("Corrupted checkpoint for " + threadId, e);
                }
            });
        } catch (Exception e) {
            log.warn("Failed to load checkpoint for {}: {} — 按无 checkpoint 处理", threadId, e.getMessage());
            return Optional.empty();
        }
    }

    public void put(String threadId, Checkpoint checkpoint) {
        if (storedNodeIds != null && !storedNodeIds.isEmpty()
                && !storedNodeIds.contains(checkpoint.getNodeId())) {
            return;
        }
        try {
            GraphCheckpoint row = repository.findById(threadId).orElseGet(() -> {
                GraphCheckpoint fresh = new GraphCheckpoint();
                fresh.setThreadId(threadId);
                return fresh;
            });
            row.setCheckpointJson(writeCheckpoint(checkpoint));
            repository.save(row);
        } catch (Exception e) {
            log.warn("Failed to persist checkpoint at {} for {}: {} — 降级继续",
                    checkpoint.getNodeId(), threadId, e.getMessage());
        }
    }

    public Tag release(String threadId) {
        try {
            repository.findById(threadId).ifPresent(repository::delete);
        } catch (Exception e) {
            log.warn("Failed to release checkpoint for {}: {}", threadId, e.getMessage());
        }
        return new Tag(threadId, List.of());
    }

    // ===== 序列化往返 =====

    private String writeCheckpoint(Checkpoint checkpoint) throws IOException {
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("id", checkpoint.getId());
        wrapper.put("nodeId", checkpoint.getNodeId());
        wrapper.put("nextNodeId", checkpoint.getNextNodeId());
        if (stateSerializer != null) {
            wrapper.put("stateBase64", Base64.getEncoder()
                    .encodeToString(checkpoint.stateBytesForStorage(stateSerializer)));
        } else {
            wrapper.put("storage", checkpoint.stateForStorage());
        }
        return jsonMapper.writeValueAsString(wrapper);
    }

    @SuppressWarnings("unchecked")
    private Checkpoint parseCheckpoint(String json) throws IOException, ClassNotFoundException {
        Map<String, Object> wrapper = jsonMapper.readValue(json, Map.class);
        Checkpoint.Builder builder = Checkpoint.builder()
                .id((String) wrapper.get("id"))
                .nodeId((String) wrapper.get("nodeId"))
                .nextNodeId((String) wrapper.get("nextNodeId"));
        if (stateSerializer != null) {
            byte[] payload = Base64.getDecoder().decode((String) wrapper.get("stateBase64"));
            return builder.stateFromBytes(stateSerializer, payload).build();
        }
        return builder.stateFromVersionedStorage((Map<String, Object>) wrapper.get("storage")).build();
    }
}
