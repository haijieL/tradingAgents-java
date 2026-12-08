package com.tradingagents.core.graph;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 拓扑指纹契约：同图同指纹、异图异指纹
 */
class GraphFingerprintTest {

    private StageSpec spec(int index, String id, String phaseName, StageSpec.Mode mode,
                           List<String> nodeIds, int maxRounds) {
        return new StageSpec(index, id, phaseName, mode, nodeIds, maxRounds);
    }

    @Test
    void sameSpecsProduceSameFingerprint() {
        List<StageSpec> specs = List.of(
                spec(0, "stage_1", "市场分析师", StageSpec.Mode.SINGLE, List.of("market_analyst"), 1),
                spec(1, "stage_2", "多空辩论", StageSpec.Mode.DEBATE, List.of("bull_debater", "bear_debater"), 2));

        assertThat(GraphFingerprint.of(specs))
                .isEqualTo(GraphFingerprint.of(List.copyOf(specs)))
                .hasSize(64)
                .matches("[0-9a-f]{64}");
    }

    @Test
    void stageAddRemoveReorderChangeFingerprint() {
        StageSpec a = spec(0, "stage_1", "市场分析师", StageSpec.Mode.SINGLE, List.of("market_analyst"), 1);
        StageSpec b = spec(1, "stage_2", "投资决策", StageSpec.Mode.SINGLE, List.of("investment_decision"), 1);

        assertThat(GraphFingerprint.of(List.of(a, b)))
                .isNotEqualTo(GraphFingerprint.of(List.of(a)))          // 删阶段
                .isNotEqualTo(GraphFingerprint.of(List.of(a, b, spec(2, "stage_3", "风控",
                        StageSpec.Mode.SINGLE, List.of("risk"), 1))))   // 增阶段
                .isNotEqualTo(GraphFingerprint.of(List.of(b, a)));      // 换序
    }

    @Test
    void nodeSetChangeChangesFingerprint() {
        StageSpec three = spec(0, "stage_1", "分析师", StageSpec.Mode.PARALLEL,
                List.of("market_analyst", "news_analyst", "social_analyst"), 1);

        // enabledAgents 过滤 → 节点增减 → 指纹变化（正是要拒绝续跑的情形）
        assertThat(GraphFingerprint.of(List.of(three)))
                .isNotEqualTo(GraphFingerprint.of(List.of(spec(0, "stage_1", "分析师", StageSpec.Mode.PARALLEL,
                        List.of("market_analyst", "news_analyst"), 1))));
    }

    @Test
    void roundsAndModeChangeFingerprint() {
        assertThat(GraphFingerprint.of(List.of(spec(0, "stage_1", "辩论", StageSpec.Mode.DEBATE,
                List.of("bull", "bear"), 2))))
                .isNotEqualTo(GraphFingerprint.of(List.of(spec(0, "stage_1", "辩论", StageSpec.Mode.DEBATE,
                        List.of("bull", "bear"), 3))))
                .isNotEqualTo(GraphFingerprint.of(List.of(spec(0, "stage_1", "辩论", StageSpec.Mode.PARALLEL,
                        List.of("bull", "bear"), 2))));
    }

    @Test
    void emptySpecsProduceStableFingerprint() {
        assertThat(GraphFingerprint.of(List.of())).isEqualTo(GraphFingerprint.of(List.of()));
    }
}
