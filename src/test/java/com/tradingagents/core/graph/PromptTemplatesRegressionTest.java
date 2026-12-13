package com.tradingagents.core.graph;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 模板回归门，两类断言：
 * <ul>
 *   <li>上下文注入形态的模板（DEBATE/DECISION/CIO/TRADER）与退役前的
 *       buildUserPrompt 规格快照逐字节相等——锁定「模板 + 变量表」语义不被破坏；</li>
 *   <li>工具自查取数形态的模板（四分析师 + 风控）以 fixtures 为权威：
 *       不引用预取上下文键，分析日期/研报分段按状态渲染。</li>
 * </ul>
 *
 * legacyBuildUserPrompt 是原产品代码的规格快照（已从 DynamicPipelineAgent 删除）。
 */
class PromptTemplatesRegressionTest {

    // ===== 状态样本 =====

    private static Map<String, Object> fullState() {
        Map<String, Object> data = new HashMap<>();
        data.put(StateKeys.STOCK_CODE, "600519");
        data.put(StateKeys.STOCK_NAME, "贵州茅台");
        data.put(StateKeys.ANALYSIS_TIME, java.time.LocalDateTime.of(2026, 12, 12, 10, 30));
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
    void analystTemplatesAreToolDrivenWithoutContextSections() {
        // 工具自查取数：只携带股票标识与任务指令，预取上下文键一律不进模板
        for (String contextType : List.of("ANALYST_MARKET", "ANALYST_NEWS", "ANALYST_SOCIAL", "ANALYST_FUNDAMENTAL")) {
            String template = B1PromptTemplateFixtures.BY_CONTEXT_TYPE.get(contextType);
            assertThat(template)
                    .as("contextType=%s 不应引用预取上下文键", contextType)
                    .doesNotContain("{{kline_context}}")
                    .doesNotContain("{{technical_indicators}}")
                    .doesNotContain("{{volume_price_context}}")
                    .doesNotContain("{{fundamental_data}}")
                    .doesNotContain("{{news_context}}")
                    .doesNotContain("{{market_sentiment_context}}")
                    .doesNotContain("{{sector_context}}")
                    .doesNotContain("{{index_trend_context}}");

            String rendered = PromptTemplates.render("n", template, fullState());
            assertThat(rendered)
                    .as("contextType=%s 渲染应含股票标识与分析日期", contextType)
                    .startsWith("股票：贵州茅台（600519）")
                    .contains("分析日期：2026-12-12")
                    .contains("调用工具");
        }
    }

    @Test
    void analystTemplatesRenderBlankAnalysisDateWhenTimeAbsent() {
        String template = B1PromptTemplateFixtures.BY_CONTEXT_TYPE.get("ANALYST_MARKET");
        String rendered = PromptTemplates.render("n", template, minimalState());
        assertThat(rendered).startsWith("股票：贵州茅台（600519）\n分析日期：");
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
    void riskTemplateEatsAnalystReportsInsteadOfPrefetchedData() {
        String rendered = PromptTemplates.render("n", B1PromptTemplateFixtures.RISK, fullState());
        assertThat(rendered)
                .contains("=== 辩论裁定 ===")
                .contains("=== 多空辩论记录 ===")
                .contains("=== 技术面分析 ===\n\n市场研报文本")
                .contains("=== 基本面分析 ===\n\n基本面研报文本")
                .doesNotContain("=== 风控参考数据 ===")
                .doesNotContain("日线样本");
    }

    @Test
    void riskTemplateSkipsMissingReportSections() {
        Map<String, Object> data = minimalState();
        data.put(StateKeys.RESEARCH_DECISION, "裁定文本");
        String rendered = PromptTemplates.render("n", B1PromptTemplateFixtures.RISK, data);
        assertThat(rendered)
                .contains("裁定文本")
                .doesNotContain("技术面分析")
                .doesNotContain("基本面分析");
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
