package com.tradingagents.core.graph;

import com.tradingagents.api.entity.PipelineNode;
import com.tradingagents.api.repository.PipelineNodeRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PipelineServiceTest {

    @Mock
    private PipelineNodeRepository nodeRepository;
    @Mock
    private ReactAgentNodeFactory agentFactory;

    private PipelineService newService() {
        return new PipelineService(nodeRepository, agentFactory);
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
                node("bull_debater", "多方辩手", "DECISION", 2, 0, "DEBATE", 2),
                node("bear_debater", "空方辩手", "DECISION", 2, 1, "DEBATE", 2),
                node("investment_decision", "投资决策", "DECISION", 3, 0, "AUTO", 2),
                node("risk_aggressive", "激进风控", "RISK", 4, 0, "DEBATE", 3),
                node("risk_conservative", "保守风控", "RISK", 4, 1, "DEBATE", 3)
        );
    }

    @Test
    void noFilterBuildsAllStages() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        AgentGraph graph = newService().buildGraph();

        assertThat(graph.getStages()).hasSize(4);
        assertThat(graph.getStages()).extracting(GraphNode::getId)
                .containsExactly("stage_1", "stage_2", "stage_3", "stage_4");
        assertThat(graph.getStages().get(0).getMode()).isEqualTo(GraphNode.ExecutionMode.PARALLEL);
        assertThat(graph.getStages().get(0).getNodes()).hasSize(3);
        assertThat(graph.getStages().get(1).getMode()).isEqualTo(GraphNode.ExecutionMode.DEBATE);
        assertThat(graph.getStages().get(1).getMaxRounds()).isEqualTo(2);
    }

    @Test
    void emptyFilterMeansAllEnabled() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        AgentGraph graph = newService().buildGraph(List.of());

        assertThat(graph.getStages()).hasSize(4);
    }

    @Test
    void filterKeepsOnlySelectedNodesAndDropsEmptyStages() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        // 只要市场分析师 + 投资决策：stage_2 / stage_4 整阶段被剔除
        AgentGraph graph = newService().buildGraph(Set.of("market_analyst", "investment_decision"));

        assertThat(graph.getStages()).extracting(GraphNode::getId)
                .containsExactly("stage_1", "stage_3");
        assertThat(graph.getStages().get(0).getNodes())
                .extracting(n -> n.getId())
                .containsExactly("market_analyst");
    }

    @Test
    void debateStageDegradesToSingleWhenOneDebaterLeft() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        AgentGraph graph = newService().buildGraph(Set.of("bull_debater", "investment_decision"));

        assertThat(graph.getStages()).extracting(GraphNode::getId)
                .containsExactly("stage_2", "stage_3");
        assertThat(graph.getStages().get(0).getMode()).isEqualTo(GraphNode.ExecutionMode.SINGLE);
        assertThat(graph.getStages().get(0).getNodes()).hasSize(1);
    }

    @Test
    void filterMatchingNothingThrows() {
        when(nodeRepository.findByEnabledTrueOrderByStageOrderAscPositionInStageAsc()).thenReturn(defaultNodes());

        assertThatThrownBy(() -> newService().buildGraph(Set.of("nonexistent_agent")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("所选 Agent");
    }
}
