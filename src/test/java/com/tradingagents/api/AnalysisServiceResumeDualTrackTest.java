package com.tradingagents.api;

import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.checkpoint.Checkpoint;
import com.tradingagents.api.dto.AnalysisResponse;
import com.tradingagents.api.entity.GraphCheckpoint;
import com.tradingagents.api.entity.AnalysisReport;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import com.tradingagents.api.repository.AnalysisReportRepository;
import com.tradingagents.api.repository.PipelineNodeRepository;
import com.tradingagents.config.AgentModelConfigService;
import com.tradingagents.core.graph.DbCheckpointSaver;
import com.tradingagents.core.graph.GraphFingerprint;
import com.tradingagents.core.graph.GraphRunContext;
import com.tradingagents.core.graph.PipelineService;
import com.tradingagents.core.graph.ReactAgentNodeFactory;
import com.tradingagents.core.graph.RunMetrics;
import com.tradingagents.core.graph.SaaGraphRunner;
import com.tradingagents.core.graph.StageSpec;
import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyFundamentalProvider;
import com.tradingagents.data.provider.EastmoneyNewsProvider;
import com.tradingagents.data.provider.MarketSentimentProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.data.service.MarketDataService;
import com.tradingagents.memory.AgentMemoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.ai.chat.messages.AssistantMessage;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AnalysisService resume 双轨分流：指纹不匹配拒绝续跑 / 无 checkpoint 行回退快照轨
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnalysisServiceResumeDualTrackTest {

    private static final long REPORT_ID = 7L;

    @Mock
    private MarketDataService marketDataService;
    @Mock
    private EastmoneyNewsProvider newsProvider;
    @Mock
    private EastmoneyFundamentalProvider fundamentalProvider;
    @Mock
    private MarketSentimentProvider sentimentProvider;
    @Mock
    private ClsTelegraphProvider clsProvider;
    @Mock
    private TencentDataProvider tencentProvider;
    @Mock
    private AnalysisReportRepository reportRepository;
    @Mock
    private GraphCheckpointRepository checkpointRepository;
    @Mock
    private AgentMemoryService memoryService;
    @Mock
    private PipelineNodeRepository nodeRepository;
    @Mock
    private ReactAgentNodeFactory agentFactory;
    @Mock
    private AgentModelConfigService modelConfigService;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private AnalysisService service;
    /** 真实 PipelineService 的 spy：建图/规格装载走真代码，nodeRepository 注入 mock 数据 */
    private PipelineService pipelineService;
    /** checkpoint 行的内存替身（save/delete/findById 全真语义） */
    private Map<String, String> rows;
    /** 节点真实执行计数：快照轨入口路由会跳过 stage_1（market 不执行），native 轨同理 */
    private final AtomicInteger marketCalls = new AtomicInteger();
    private final AtomicInteger newsCalls = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        rows = new ConcurrentHashMap<>();
        when(checkpointRepository.findById(anyString())).thenAnswer(inv -> {
            String json = rows.get((String) inv.getArgument(0));
            if (json == null) {
                return Optional.empty();
            }
            GraphCheckpoint row = new GraphCheckpoint();
            row.setThreadId((String) inv.getArgument(0));
            row.setCheckpointJson(json);
            return Optional.of(row);
        });
        when(checkpointRepository.save(any(GraphCheckpoint.class))).thenAnswer(inv -> {
            GraphCheckpoint row = inv.getArgument(0);
            rows.put(row.getThreadId(), row.getCheckpointJson());
            return row;
        });
        doAnswer(inv -> {
            rows.remove(((GraphCheckpoint) inv.getArgument(0)).getThreadId());
            return null;
        }).when(checkpointRepository).delete(any(GraphCheckpoint.class));

        when(reportRepository.findById(REPORT_ID)).thenReturn(Optional.of(newReport(null)));
        when(reportRepository.save(any(AnalysisReport.class))).thenAnswer(inv -> inv.getArgument(0));

        // 2 个单节点文本阶段：market / news，节点 mock 瞬时成功；快照轨入口路由会跳过 stage_1
        AtomicInteger marketCallsRef = marketCalls;
        AtomicInteger newsCallsRef = newsCalls;
        when(agentFactory.create(any(), any(RunMetrics.class))).thenAnswer(inv -> {
            com.tradingagents.api.entity.PipelineNode cfg = inv.getArgument(0);
            AtomicInteger counter = "market_analyst".equals(cfg.getNodeKey()) ? marketCallsRef : newsCallsRef;
            ReactAgent agent = org.mockito.Mockito.mock(ReactAgent.class);
            when(agent.call(anyString())).thenAnswer(c -> {
                counter.incrementAndGet();
                return new AssistantMessage("mock输出:" + cfg.getNodeKey());
            });
            return agent;
        });
        org.mockito.Mockito.lenient().when(modelConfigService.getConfig(anyString()))
                .thenReturn(new AgentModelConfigService.AgentModelConfig("any", "any", "1", "qwen"));
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc())
                .thenReturn(List.of(
                        node("market_analyst", "市场分析师", "ANALYST_MARKET", 1),
                        node("news_analyst", "消息面分析师", "ANALYST_NEWS", 2)));
        pipelineService = org.mockito.Mockito.spy(
                new PipelineService(nodeRepository, agentFactory, modelConfigService));
        service = new AnalysisService(pipelineService, marketDataService, newsProvider, fundamentalProvider,
                sentimentProvider, clsProvider, tencentProvider, reportRepository, checkpointRepository,
                memoryService, jsonMapper);
    }
    private AnalysisReport newReport(String fingerprint) {
        AnalysisReport report = new AnalysisReport();
        report.setId(REPORT_ID);
        report.setStockCode("600000");
        report.setStatus("FAILED");
        report.setStage("stage_1");
        report.setGraphFingerprint(fingerprint);
        report.setStateSnapshot(jsonMapper.writeValueAsString(Map.of(
                "enabledAgents", List.of("market_analyst", "news_analyst"),
                "totalTokens", 100)));
        return report;
    }

    private com.tradingagents.api.entity.PipelineNode node(String nodeKey, String displayName,
                                                           String contextType, int stageOrder) {
        com.tradingagents.api.entity.PipelineNode n = new com.tradingagents.api.entity.PipelineNode();
        n.setNodeKey(nodeKey);
        n.setDisplayName(displayName);
        n.setContextType(contextType);
        n.setStageOrder(stageOrder);
        n.setPositionInStage(0);
        n.setEnabled(true);
        n.setStageType("AUTO");
        n.setDebateRounds(2);
        n.setUserPromptTemplate("请分析");
        return n;
    }

    /** 与真实建图同源的指纹（直接按节点仓库同构的规格列表计算） */
    private String currentFingerprint() {
        return GraphFingerprint.of(List.of(
                new StageSpec(0, "stage_1", "市场分析师", StageSpec.Mode.SINGLE, List.of("market_analyst"), 1),
                new StageSpec(1, "stage_2", "消息面分析师", StageSpec.Mode.SINGLE, List.of("news_analyst"), 1)));
    }

    /** 用 saver 真实序列化路径写入 stage_1__exit 边界 checkpoint 行 */
    private void seedCheckpointRow() {
        DbCheckpointSaver saver = DbCheckpointSaver.forStageBoundaries(checkpointRepository, jsonMapper, List.of(
                new StageSpec(0, "stage_1", "市场分析师", StageSpec.Mode.SINGLE, List.of("market_analyst"), 1),
                new StageSpec(1, "stage_2", "消息面分析师", StageSpec.Mode.SINGLE, List.of("news_analyst"), 1)));
        saver.put(SaaGraphRunner.threadIdFor(REPORT_ID), Checkpoint.builder()
                .id("cp-1").nodeId("stage_1__exit").nextNodeId("stage_2__entry")
                .state(Map.of("market_report", "旧产出"))
                .build());
    }

    @Test
    void fingerprintMismatchRejectsResumeWithoutExecution() {
        seedCheckpointRow();
        when(reportRepository.findById(REPORT_ID)).thenReturn(Optional.of(newReport("deadbeef")));

        assertThatThrownBy(() -> service.resumeWithEvents(REPORT_ID, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("拓扑已变化");

        // 拒绝后：报告落 FAILED（RUNNING → FAILED 两次 save）、checkpoint 行保留（不误清）、零节点执行
        ArgumentCaptor<AnalysisReport> captor = ArgumentCaptor.forClass(AnalysisReport.class);
        verify(reportRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues().get(1).getStatus()).isEqualTo("FAILED");
        assertThat(rows).containsKey(SaaGraphRunner.threadIdFor(REPORT_ID));
        assertThat(marketCalls.get()).isZero();
        assertThat(newsCalls.get()).isZero();
    }

    @Test
    void missingCheckpointRowFallsBackToSnapshotTrack() {
        when(reportRepository.findById(REPORT_ID)).thenReturn(Optional.of(newReport(null)));

        // 旧报告无 checkpoint 行、无指纹 → 快照轨：RESUME_STAGE=1 入口路由跳过 stage_1
        AnalysisResponse response = service.resumeWithEvents(REPORT_ID, null);

        assertThat(response).isNotNull();
        assertThat(marketCalls.get()).isZero();      // stage_1 被入口路由跳过
        assertThat(newsCalls.get()).isEqualTo(1);    // stage_2 真实执行
        // RUNNING save + 阶段断点回调 save + 终态 save；末次为 COMPLETED 且补写拓扑指纹
        // （后续再失败即可走 native 轨）
        ArgumentCaptor<AnalysisReport> captor = ArgumentCaptor.forClass(AnalysisReport.class);
        verify(reportRepository, atLeastOnce()).save(captor.capture());
        AnalysisReport last = captor.getAllValues().get(captor.getAllValues().size() - 1);
        assertThat(last.getStatus()).isEqualTo("COMPLETED");
        assertThat(last.getGraphFingerprint()).isEqualTo(currentFingerprint());
    }
}
