package com.tradingagents.core.graph;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1 回归门：模板渲染与退役前的 buildUserPrompt **逐字节相等**（45 项断言：
 * 8 个 contextType × 5 种状态组合）。构建时用于证明模板转译忠实；
 * 现在锁定「模板 + 变量表」的语义不被将来改动破坏。
 *
 * 本类内的 legacyBuildUserPrompt 是原产品代码的规格快照（已从
 * DynamicPipelineAgent 删除）——它是模板必须复现的字节级真值。
 */
class PromptTemplatesRegressionTest {

    // ===== 状态样本 =====

    private static Map<String, Object> fullState() {
        Map<String, Object> data = new HashMap<>();
        data.put(StateKeys.STOCK_CODE, "600519");
        data.put(StateKeys.STOCK_NAME, "贵州茅台");
        data.put(StateKeys.KLINE_CONTEXT, "日线样本\n周线样本");
        data.put(StateKeys.TECHNICAL_INDICATORS, "MACD 金叉");
        data.put(StateKeys.VOLUME_PRICE_CONTEXT, "量价齐升样本");
        data.put(StateKeys.FUNDAMENTAL_DATA, "PE 30.5，PB 12.1");
        data.put(StateKeys.NEWS_CONTEXT, "新闻样本标题");
        data.put(StateKeys.MARKET_SENTIMENT_CONTEXT, "上涨 3200 家");
        data.put(StateKeys.SECTOR_CONTEXT, "白酒板块样本");
        data.put(StateKeys.INDEX_TREND_CONTEXT, "上证指数样本");
        data.put(StateKeys.MARKET_REPORT, "市场研报文本");
        data.put(StateKeys.NEWS_REPORT, "新闻研报文本");
        data.put(StateKeys.SOCIAL_REPORT, "舆情研报文本");
        data.put(StateKeys.FUNDAMENTAL_REPORT, "基本面研报文本");
        data.put(StateKeys.RESEARCH_DECISION, "辩论裁定文本");
        data.put(StateKeys.TRADE_DECISION, "风控意见文本");
        data.put(StateKeys.RECALLED_MEMORIES, "历史经验文本");
        data.put(StateKeys.DEBATE_HISTORY, List.of("多头第一轮观点", "空头第一轮观点"));
        return data;
    }

    private static Map<String, Object> minimalState() {
        Map<String, Object> data = new HashMap<>();
        data.put(StateKeys.STOCK_CODE, "600519");
        data.put(StateKeys.STOCK_NAME, "贵州茅台");
        return data;
    }

    private static Map<String, Object> partialState() {
        Map<String, Object> data = fullState();
        data.remove(StateKeys.VOLUME_PRICE_CONTEXT);
        data.remove(StateKeys.SECTOR_CONTEXT);
        data.remove(StateKeys.RESEARCH_DECISION);
        data.remove(StateKeys.DEBATE_HISTORY);
        data.remove(StateKeys.RECALLED_MEMORIES);
        return data;
    }

    private static Map<String, Object> historyOnlyState() {
        Map<String, Object> data = minimalState();
        data.put(StateKeys.DEBATE_HISTORY, List.of("多头观点", "空头观点"));
        data.put(StateKeys.MARKET_REPORT, "仅市场研报");
        return data;
    }

    private static Map<String, Object> memoriesOnlyState() {
        Map<String, Object> data = minimalState();
        data.put(StateKeys.RECALLED_MEMORIES, "仅历史经验");
        data.put(StateKeys.RESEARCH_DECISION, "裁定");
        return data;
    }

    // ===== 断言 =====

    private void assertByteEquals(String contextType, Map<String, Object> data) {
        String template = B1PromptTemplateFixtures.BY_CONTEXT_TYPE.get(contextType);
        String legacy = legacyBuildUserPrompt(contextType, data);
        String rendered = PromptTemplates.render("n", template, data);
        assertThat(rendered)
                .as("contextType=%s 的模板渲染应与 buildUserPrompt 规格逐字节一致", contextType)
                .isEqualTo(legacy);
    }

    @Test
    void analystMarketByteEquals() {
        assertByteEquals("ANALYST_MARKET", fullState());
        assertByteEquals("ANALYST_MARKET", minimalState());
        assertByteEquals("ANALYST_MARKET", partialState());
    }

    @Test
    void analystNewsByteEquals() {
        assertByteEquals("ANALYST_NEWS", fullState());
        assertByteEquals("ANALYST_NEWS", minimalState());
        assertByteEquals("ANALYST_NEWS", partialState());
    }

    @Test
    void analystSocialByteEquals() {
        assertByteEquals("ANALYST_SOCIAL", fullState());
        assertByteEquals("ANALYST_SOCIAL", minimalState());
        assertByteEquals("ANALYST_SOCIAL", partialState());
    }

    @Test
    void analystFundamentalByteEquals() {
        assertByteEquals("ANALYST_FUNDAMENTAL", fullState());
        assertByteEquals("ANALYST_FUNDAMENTAL", minimalState());
        assertByteEquals("ANALYST_FUNDAMENTAL", partialState());
    }

    @Test
    void debateByteEquals() {
        assertByteEquals("DEBATE", fullState());
        assertByteEquals("DEBATE", minimalState());
        assertByteEquals("DEBATE", partialState());
        assertByteEquals("DEBATE", historyOnlyState());
        assertByteEquals("DEBATE", memoriesOnlyState());
    }

    @Test
    void decisionByteEquals() {
        assertByteEquals("DECISION", fullState());
        assertByteEquals("DECISION", minimalState());
        assertByteEquals("DECISION", partialState());
        assertByteEquals("DECISION", historyOnlyState());
        assertByteEquals("DECISION", memoriesOnlyState());
    }

    @Test
    void riskByteEquals() {
        assertByteEquals("RISK", fullState());
        assertByteEquals("RISK", minimalState());
        assertByteEquals("RISK", partialState());
        assertByteEquals("RISK", historyOnlyState());
        assertByteEquals("RISK", memoriesOnlyState());
    }

    @Test
    void cioByteEquals() {
        assertByteEquals("CIO", fullState());
        assertByteEquals("CIO", minimalState());
        assertByteEquals("CIO", partialState());
        assertByteEquals("CIO", historyOnlyState());
        assertByteEquals("CIO", memoriesOnlyState());
    }

    @Test
    void defaultBranchByteEquals() {
        assertByteEquals("TRADER", fullState());
        assertByteEquals("TRADER", minimalState());
        assertByteEquals("TRADER", partialState());
        assertByteEquals("TRADER", historyOnlyState());
        assertByteEquals("TRADER", memoriesOnlyState());
    }

    @Test
    void blankTemplateFailsFastWithClearMessage() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> PromptTemplates.render("some_node", "  ", Map.of(StateKeys.STOCK_CODE, "600519")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("user_prompt_template")
                .hasMessageContaining("some_node");
    }

    // ===== 规格快照：原 DynamicPipelineAgent.buildUserPrompt（B1 已从产品代码删除） =====

    @SuppressWarnings("unchecked")
    private static String legacyBuildUserPrompt(String contextType, Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("股票：%s（%s）\n\n", StateKeys.str(data, StateKeys.STOCK_NAME),
                StateKeys.str(data, StateKeys.STOCK_CODE)));

        switch (contextType) {
            case "ANALYST_MARKET" -> {
                appendContext(sb, data, StateKeys.KLINE_CONTEXT, "=== K线数据 ===");
                appendContext(sb, data, StateKeys.TECHNICAL_INDICATORS, "=== 技术指标 ===");
                appendContext(sb, data, StateKeys.VOLUME_PRICE_CONTEXT, "=== 量价数据 ===");
                appendContext(sb, data, StateKeys.FUNDAMENTAL_DATA, "=== 估值参考(PE/PB/市值) ===");
            }
            case "ANALYST_NEWS" -> {
                appendContext(sb, data, StateKeys.NEWS_CONTEXT, "=== 新闻数据 ===");
                sb.append("请使用工具获取最新财联社快讯，结合以上新闻数据进行分析。\n");
            }
            case "ANALYST_SOCIAL" -> {
                appendContext(sb, data, StateKeys.MARKET_SENTIMENT_CONTEXT, "=== 市场情绪 ===");
                appendContext(sb, data, StateKeys.SECTOR_CONTEXT, "=== 板块数据 ===");
                appendContext(sb, data, StateKeys.INDEX_TREND_CONTEXT, "=== 大盘指数走势 ===");
                appendContext(sb, data, StateKeys.KLINE_CONTEXT, "=== K线数据 ===");
                appendContext(sb, data, StateKeys.NEWS_CONTEXT, "=== 新闻数据 ===");
            }
            case "ANALYST_FUNDAMENTAL" -> {
                // 基本面上下文文本自带「=== 基本面数据 ===」标题，直接拼接不另加标题
                Object fundamentalData = data.get(StateKeys.FUNDAMENTAL_DATA);
                if (fundamentalData != null && !fundamentalData.toString().isBlank()) {
                    sb.append(fundamentalData).append("\n\n");
                }
            }
            case "DEBATE" -> {
                sb.append("=== 四份独立研报 ===\n\n");
                sb.append(analystReports(data));
                String debateHistory = debateHistory(data);
                if (debateHistory != null && !debateHistory.isBlank()) {
                    sb.append("\n=== 对方论点（请逐条反驳） ===\n\n");
                    sb.append(debateHistory);
                }
                appendMemories(sb, data);
            }
            case "DECISION" -> {
                sb.append("=== 四份独立研报 ===\n\n");
                sb.append(analystReports(data));
                String judgeDebateHistory = debateHistory(data);
                if (judgeDebateHistory != null && !judgeDebateHistory.isBlank()) {
                    sb.append("\n=== 多空双方论点 ===\n\n");
                    sb.append(judgeDebateHistory);
                }
                appendMemories(sb, data);
            }
            case "RISK" -> {
                sb.append("=== 辩论裁定 ===\n\n");
                sb.append(orEmpty(StateKeys.str(data, StateKeys.RESEARCH_DECISION)));
                String riskDebateHistory = debateHistory(data);
                if (riskDebateHistory != null && !riskDebateHistory.isBlank()) {
                    sb.append("\n\n=== 多空辩论记录 ===\n\n");
                    sb.append(riskDebateHistory);
                }
                appendContext(sb, data, StateKeys.RISK_DATA, "\n\n=== 风控参考数据 ===");
                appendContext(sb, data, StateKeys.KLINE_CONTEXT, "\n\n=== K线数据 ===");
                appendMemories(sb, data);
            }
            case "CIO" -> {
                sb.append("=== 辩论裁定 ===\n\n");
                sb.append(orEmpty(StateKeys.str(data, StateKeys.RESEARCH_DECISION)));
                sb.append("\n\n=== 风控审查意见 ===\n\n");
                sb.append(orEmpty(StateKeys.str(data, StateKeys.TRADE_DECISION)));
                String cioDebateHistory = debateHistory(data);
                if (cioDebateHistory != null && !cioDebateHistory.isBlank()) {
                    sb.append("\n\n=== 多空辩论记录 ===\n\n");
                    sb.append(cioDebateHistory);
                }
                appendContext(sb, data, StateKeys.FUNDAMENTAL_DATA, "\n\n=== 估值数据 ===");
                appendMemories(sb, data);
            }
            default -> {
                sb.append(analystReports(data));
                String researchDecision = StateKeys.str(data, StateKeys.RESEARCH_DECISION);
                if (researchDecision != null) {
                    sb.append("\n=== 辩论裁定 ===\n").append(researchDecision).append("\n");
                }
                String tradeDecision = StateKeys.str(data, StateKeys.TRADE_DECISION);
                if (tradeDecision != null) {
                    sb.append("\n=== 风控审查 ===\n").append(tradeDecision).append("\n");
                }
                appendMemories(sb, data);
            }
        }

        return sb.toString();
    }

    private static void appendContext(StringBuilder sb, Map<String, Object> data, String key, String title) {
        Object value = data.get(key);
        if (value != null && !value.toString().isBlank()) {
            sb.append(title).append("\n\n").append(value).append("\n\n");
        }
    }

    private static void appendMemories(StringBuilder sb, Map<String, Object> data) {
        String memories = StateKeys.str(data, StateKeys.RECALLED_MEMORIES);
        if (memories != null && !memories.isBlank()) {
            sb.append("\n=== 历史经验记忆（仅供参考） ===\n\n").append(memories).append("\n");
        }
    }

    private static String orEmpty(String s) {
        return s != null ? s : "（无）";
    }

    private static String analystReports(Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        String market = StateKeys.str(data, StateKeys.MARKET_REPORT);
        String news = StateKeys.str(data, StateKeys.NEWS_REPORT);
        String social = StateKeys.str(data, StateKeys.SOCIAL_REPORT);
        String fundamental = StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT);
        if (market != null) sb.append("## 技术面分析\n").append(market).append("\n\n");
        if (news != null) sb.append("## 消息面分析\n").append(news).append("\n\n");
        if (social != null) sb.append("## 舆情分析\n").append(social).append("\n\n");
        if (fundamental != null) sb.append("## 基本面分析\n").append(fundamental).append("\n\n");
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static String debateHistory(Map<String, Object> data) {
        Object history = data.get(StateKeys.DEBATE_HISTORY);
        if (history instanceof List<?> list && !list.isEmpty()) {
            return String.join("\n\n---\n\n", (List<String>) list);
        }
        return null;
    }
}
