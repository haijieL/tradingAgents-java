package com.tradingagents.core.graph;

import com.tradingagents.api.dto.TradeDecision;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 决策节点结构化产出闸门：合格产出携带正文与 state 写入（方向经归一），
 * 空白/无标题/英文旁白被拒绝触发纯文本降级。
 */
class DynamicPipelineAgentStructuredVerdictTest {

    private static final String REPORT = "## 操作方向\n持有。\n## 止损位（铁律）\n跌破 1600 元止损。";

    @Test
    void acceptableReportCarriesNormalizedDirectionAndConfidence() {
        DynamicPipelineAgent.StructuredVerdict verdict = DynamicPipelineAgent.StructuredVerdict.of(
                new TradeDecision("做多", 0.8, REPORT));

        assertThat(verdict.rejectReason()).isNull();
        assertThat(verdict.report()).isEqualTo(REPORT);
        assertThat(verdict.stateWrites())
                .containsEntry(StateKeys.TRADE_DECISION_DIRECTION, "买入")
                .containsEntry(StateKeys.TRADE_DECISION_CONFIDENCE, 0.8);
    }

    @Test
    void unknownDirectionNormalizesToUnknown() {
        DynamicPipelineAgent.StructuredVerdict verdict = DynamicPipelineAgent.StructuredVerdict.of(
                new TradeDecision("看看再说", null, REPORT));

        assertThat(verdict.rejectReason()).isNull();
        assertThat(verdict.stateWrites())
                .containsEntry(StateKeys.TRADE_DECISION_DIRECTION, "未知")
                .doesNotContainKey(StateKeys.TRADE_DECISION_CONFIDENCE);
    }

    @Test
    void blankDirectionWritesNoDirectionKey() {
        DynamicPipelineAgent.StructuredVerdict verdict = DynamicPipelineAgent.StructuredVerdict.of(
                new TradeDecision("  ", null, REPORT));

        assertThat(verdict.rejectReason()).isNull();
        assertThat(verdict.stateWrites()).isEmpty();
    }

    @Test
    void rejectsBlankNullAndUntitledAndAside() {
        assertThat(DynamicPipelineAgent.StructuredVerdict.of(null).rejectReason()).isEqualTo("null");
        assertThat(DynamicPipelineAgent.StructuredVerdict.of(new TradeDecision("买入", 0.5, "  ")).rejectReason())
                .isEqualTo("blank");
        assertThat(DynamicPipelineAgent.StructuredVerdict.of(new TradeDecision("买入", 0.5, "看好后市。")).rejectReason())
                .isEqualTo("no-markdown-heading");
        assertThat(DynamicPipelineAgent.StructuredVerdict.of(
                new TradeDecision("买入", 0.5,
                        "I will analyze the market data first before writing the report.\n## 操作方向\n买入。"))
                .rejectReason()).isEqualTo("english-aside");
        // 被拒时正文与写入均为 null
        DynamicPipelineAgent.StructuredVerdict rejected =
                DynamicPipelineAgent.StructuredVerdict.of(new TradeDecision("买入", 0.5, "看好后市。"));
        assertThat(rejected.report()).isNull();
        assertThat(rejected.stateWrites()).isNull();
    }
}
