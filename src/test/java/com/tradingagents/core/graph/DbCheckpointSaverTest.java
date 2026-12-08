package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.checkpoint.Checkpoint;
import com.tradingagents.api.entity.GraphCheckpoint;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 通用 DB checkpoint saver 的过滤/不过滤/降级/序列化往返契约
 */
@ExtendWith(MockitoExtension.class)
class DbCheckpointSaverTest {

    private static final String THREAD_ID = "analysis-42";

    @Mock
    private GraphCheckpointRepository repository;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @BeforeEach
    void setUp() {
    }

    private Checkpoint checkpoint(String nodeId, Map<String, Object> state) {
        return Checkpoint.builder()
                .id("cp-" + nodeId)
                .nodeId(nodeId)
                .nextNodeId("stage_2__entry")
                .state(state)
                .build();
    }

    private RunnableConfig config() {
        return RunnableConfig.builder().threadId(THREAD_ID).build();
    }

    /** 边界形态：只存 exit 屏障（分析流水线崩溃续跑必须从阶段边界起步） */
    private DbCheckpointSaver boundarySaver() {
        return DbCheckpointSaver.forStageBoundaries(repository, jsonMapper, List.of(
                new StageSpec(0, "stage_1", "市场分析师", StageSpec.Mode.SINGLE, List.of("market_analyst"), 1),
                new StageSpec(1, "stage_2", "消息面分析师", StageSpec.Mode.SINGLE, List.of("news_analyst"), 1)));
    }

    @Test
    void nonBoundaryPutIsDroppedWhenFiltered() {
        DbCheckpointSaver saver = boundarySaver();
        // 框架每节点转换后都 put：entry/业务节点/START 前一份都必须被丢弃
        saver.put(config(), checkpoint("stage_1__entry", Map.of()));
        saver.put(config(), checkpoint("market_analyst", Map.of()));
        saver.put(config(), checkpoint("__START__", Map.of()));

        verify(repository, never()).save(any());
    }

    @Test
    void everyNodeIsStoredWithoutFilter() {
        // 不过滤形态（长生命周期会话图）：所有节点的 checkpoint 都入库
        DbCheckpointSaver saver = new DbCheckpointSaver(repository, jsonMapper);
        when(repository.findById(THREAD_ID)).thenReturn(Optional.empty());

        saver.put(config(), checkpoint("stage_1__entry", Map.of()));
        saver.put(config(), checkpoint("market_analyst", Map.of("k", "v")));
        saver.put(config(), checkpoint("stage_1__exit", Map.of()));

        ArgumentCaptor<GraphCheckpoint> captor = ArgumentCaptor.forClass(GraphCheckpoint.class);
        verify(repository, times(3)).save(captor.capture());
        List<String> jsons = captor.getAllValues().stream().map(GraphCheckpoint::getCheckpointJson).toList();
        assertThat(jsons).hasSize(3);
        assertThat(jsons.get(0)).contains("stage_1__entry");
        assertThat(jsons.get(1)).contains("market_analyst").contains("\"k\":\"v\"");
        assertThat(jsons.get(2)).contains("stage_1__exit");
    }

    @Test
    void boundaryPutUpsertsSingleRow() {
        DbCheckpointSaver saver = boundarySaver();
        when(repository.findById(THREAD_ID)).thenReturn(Optional.empty());

        saver.put(config(), checkpoint("stage_1__exit", Map.of("key", "v1")));
        ArgumentCaptor<GraphCheckpoint> captor = ArgumentCaptor.forClass(GraphCheckpoint.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getThreadId()).isEqualTo(THREAD_ID);
        assertThat(captor.getValue().getCheckpointJson()).contains("stage_1__exit");

        // 同线程再次 put = upsert 同一行（findById 命中已有行；首行与复用行是同一实例 → 两次 save）
        GraphCheckpoint existing = captor.getValue();
        when(repository.findById(THREAD_ID)).thenReturn(Optional.of(existing));
        saver.put(config(), checkpoint("stage_2__exit", Map.of("key", "v2")));
        verify(repository, times(2)).save(existing);
        assertThat(existing.getCheckpointJson()).contains("stage_2__exit");
    }

    @Test
    void getRoundTripsCheckpointWithLocalDateTimeAsIsoString() {
        // LocalDateTime 落库为 ISO 字符串，恢复后按文本消费
        DbCheckpointSaver saver = boundarySaver();
        Checkpoint saved = checkpoint("stage_1__exit",
                Map.of("analysis_time", LocalDateTime.of(2026, 12, 8, 10, 30)));
        when(repository.findById(THREAD_ID)).thenReturn(Optional.empty());
        saver.put(config(), saved);
        ArgumentCaptor<GraphCheckpoint> captor = ArgumentCaptor.forClass(GraphCheckpoint.class);
        verify(repository).save(captor.capture());

        GraphCheckpoint row = new GraphCheckpoint();
        row.setThreadId(THREAD_ID);
        row.setCheckpointJson(captor.getValue().getCheckpointJson());
        when(repository.findById(THREAD_ID)).thenReturn(Optional.of(row));

        assertThat(saver.get(THREAD_ID)).hasValueSatisfying(cp -> {
            assertThat(cp.getNodeId()).isEqualTo("stage_1__exit");
            assertThat(cp.getNextNodeId()).isEqualTo("stage_2__entry");
            assertThat(cp.getState().get("analysis_time")).isEqualTo("2026-12-08T10:30:00");
        });
        // 框架视角（RunnableConfig）同构取数
        assertThat(saver.get(config())).hasValueSatisfying(cp ->
                assertThat(cp.getNodeId()).isEqualTo("stage_1__exit"));
    }

    @Test
    void missingRowMeansEmpty() {
        DbCheckpointSaver saver = boundarySaver();
        when(repository.findById(THREAD_ID)).thenReturn(Optional.empty());
        assertThat(saver.get(THREAD_ID)).isEmpty();
        assertThat(saver.get(config())).isEmpty();
        assertThat(saver.list(config())).isEmpty();
    }

    @Test
    void saverFailuresNeverPropagate() {
        DbCheckpointSaver saver = boundarySaver();
        // put 降级：save 抛异常不外抛（框架不吞 saver 异常，外抛会令整图失败）
        when(repository.findById(THREAD_ID)).thenThrow(new IllegalStateException("db down"));
        assertThatCode(() -> saver.put(config(), checkpoint("stage_1__exit", Map.of())))
                .doesNotThrowAnyException();

        // get 降级：查询失败按无 checkpoint 处理
        assertThat(saver.get(THREAD_ID)).isEmpty();

        // release 降级：删除失败不外抛
        assertThatCode(() -> saver.release(config())).doesNotThrowAnyException();
    }

    @Test
    void releaseDeletesRow() {
        DbCheckpointSaver saver = boundarySaver();
        GraphCheckpoint row = new GraphCheckpoint();
        row.setThreadId(THREAD_ID);
        when(repository.findById(THREAD_ID)).thenReturn(Optional.of(row));

        saver.release(config());

        verify(repository).delete(row);
    }
}
