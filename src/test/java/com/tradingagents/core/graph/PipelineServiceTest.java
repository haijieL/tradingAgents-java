package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.state.strategy.AppendStrategy;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.api.repository.PipelineNodeRepository;
import com.tradingagents.config.AgentModelConfigService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PipelineServiceTest {

    @Mock
    private PipelineNodeRepository nodeRepository;
    @Mock
    private ReactAgentNodeFactory agentFactory;
    @Mock
    private AgentModelConfigService modelConfigService;

    private PipelineService newService() {
        return new PipelineService(nodeRepository, agentFactory, modelConfigService);
    }

    private PipelineNode node(String nodeKey, String displayName, String contextType,
                              int stageOrder, int position, String stageType, Integer debateRounds) {
        PipelineNode n = new PipelineNode();
        n.setNodeKey(nodeKey);
        n.setDisplayName(displayName);
        n.setContextType(contextType);
        n.setStageOrder(stageOrder);
        n.setPositionInStage(position);
        n.setEnabled(true);
        n.setStageType(stageType);
        n.setDebateRounds(debateRounds);
        return n;
    }

    /** 4 阶段：并行分析师 / 多空辩论 / 投资决策 / 风控辩论 */
    private List<PipelineNode> defaultNodes() {
        return List.of(
                node("market_analyst", "市场分析师", "ANALYST_MARKET", 1, 0, "AUTO", 2),
                node("news_analyst", "消息面分析师", "ANALYST_NEWS", 1, 1, "AUTO", 2),
                node("social_analyst", "社情分析师", "ANALYST_SOCIAL", 1, 2, "AUTO", 2),
                node("bull_debater", "多方辩手", "DEBATE", 2, 0, "DEBATE", 2),
                node("bear_debater", "空方辩手", "DEBATE", 2, 1, "DEBATE", 2),
                node("investment_decision", "投资决策", "DECISION", 3, 0, "AUTO", 2),
                node("risk_aggressive", "激进风控", "RISK", 4, 0, "DEBATE", 3),
                node("risk_conservative", "保守风控", "RISK", 4, 1, "DEBATE", 3)
        );
    }

    private void stubModelConfig() {
        lenient().when(modelConfigService.getConfig(anyString()))
                .thenReturn(new AgentModelConfigService.AgentModelConfig("any", "any", "1", "qwen"));
    }

    @Test
    void noFilterBuildsAllStages() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        List<StageSpec> specs = newService().loadStageSpecs(null);

        assertThat(specs).hasSize(4);
        assertThat(specs).extracting(StageSpec::id)
                .containsExactly("stage_1", "stage_2", "stage_3", "stage_4");
        assertThat(specs.get(0).mode()).isEqualTo(StageSpec.Mode.PARALLEL);
        assertThat(specs.get(0).nodeIds()).hasSize(3);
        assertThat(specs.get(1).mode()).isEqualTo(StageSpec.Mode.DEBATE);
        assertThat(specs.get(1).maxRounds()).isEqualTo(2);
        assertThat(specs.get(2).mode()).isEqualTo(StageSpec.Mode.SINGLE);
        assertThat(specs.get(3).mode()).isEqualTo(StageSpec.Mode.DEBATE);
        assertThat(specs.get(3).maxRounds()).isEqualTo(3);
    }

    @Test
    void emptyFilterMeansAllEnabled() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        assertThat(newService().loadStageSpecs(List.of())).hasSize(4);
    }

    @Test
    void filterKeepsOnlySelectedNodesAndDropsEmptyStages() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        // 只要市场分析师 + 投资决策：stage_2 / stage_4 整阶段被剔除
        List<StageSpec> specs = newService().loadStageSpecs(Set.of("market_analyst", "investment_decision"));

        assertThat(specs).extracting(StageSpec::id)
                .containsExactly("stage_1", "stage_3");
        assertThat(specs.get(0).mode()).isEqualTo(StageSpec.Mode.SINGLE);
        assertThat(specs.get(0).nodeIds()).containsExactly("market_analyst");
    }

    @Test
    void debateStageDegradesToSingleWhenOneDebaterLeft() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        List<StageSpec> specs = newService().loadStageSpecs(Set.of("bull_debater", "investment_decision"));

        assertThat(specs).extracting(StageSpec::id)
                .containsExactly("stage_2", "stage_3");
        assertThat(specs.get(0).mode()).isEqualTo(StageSpec.Mode.SINGLE);
        assertThat(specs.get(0).nodeIds()).hasSize(1);
    }

    @Test
    void filterMatchingNothingThrows() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        assertThatThrownBy(() -> newService().loadStageSpecs(Set.of("nonexistent_agent")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("所选 Agent");
    }

    @Test
    void assembledGraphCompilesWithForkJoinDebateAndEntryRouter() {
        stubModelConfig();
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        // 全形态装配：并行分析师（单模型串行）+ 辩论条件边 + resume 入口路由——结构必须可编译
        SaaPipelineGraph pipeline = newService().buildGraph(null,
                new GraphRunContext(null, new RunMetrics(), null));

        assertThat(pipeline.stages()).hasSize(4);
        assertThat(pipeline.stateGraph()).isNotNull();
        org.assertj.core.api.Assertions.assertThatCode(() -> pipeline.stateGraph().compile())
                .doesNotThrowAnyException();
    }

    @Test
    void assembledGraphCompilesWithMultiModelParallelFork() {
        stubModelConfig();
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());
        // market_analyst 用不同模型 → stage_1 触发 fork/join（异模型组间并行）
        when(modelConfigService.getConfig("market_analyst"))
                .thenReturn(new AgentModelConfigService.AgentModelConfig("market_analyst", "市场分析师", "2", "deepseek"));

        SaaPipelineGraph pipeline = newService().buildGraph(null,
                new GraphRunContext(null, new RunMetrics(), null));

        assertThatCode(() -> pipeline.stateGraph().compile()).doesNotThrowAnyException();
    }

    @Test
    void debateHistoryKeyUsesAppendStrategyInSchema() {
        // 声明式状态 schema：debate_history 必须 APPEND（辩手论点累积语义），其余 REPLACE
        assertThat(StateKeys.schema().get(StateKeys.DEBATE_HISTORY)).isInstanceOf(AppendStrategy.class);
        assertThat(StateKeys.schema().get(StateKeys.MARKET_REPORT)).isInstanceOf(ReplaceStrategy.class);
    }
}
