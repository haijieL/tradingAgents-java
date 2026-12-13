package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.renderer.SaaStTemplateRenderer;
import org.springframework.ai.template.TemplateRenderer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prompt 模板化：DB 模板（pipeline_node.user_prompt_template）→ 用户提示词。
 * 渲染器用 SAA 的 {@link SaaStTemplateRenderer} 换 {{ }} 定界符——默认 {} 会撞
 * prompt 里的 JSON 示例与中文花括号；THROW 模式下模板引用变量表之外的键即抛错。
 *
 * 变量表 = OverAllState 标量键 + 派生键 debate_history_text（List 不进模板，
 * 由 Java 拼成 "\n\n---\n\n" 分隔文本，分段标题留在模板里）+ 可选键统一补 null 占位。
 * null 占位的依据（已实证，见 SaaTemplateRendererContractTest）：ST4 校验按 keySet
 * 判定（null 值即算已提供）、{{k}} null 渲染空、{{if(k)}} null 整段跳过；而 "" 是
 * 真值不能用。ST4 的 null= 默认值选项会被校验器把关键字 "null" 误判成必需变量，
 * 模板一律不用它。
 */
public final class PromptTemplates {

    /** 模板可引用、但执行路径上不保证存在的键——渲染前统一补 null 占位 */
    private static final Set<String> OPTIONAL_KEYS = Set.of(
            StateKeys.KLINE_CONTEXT, StateKeys.TECHNICAL_INDICATORS, StateKeys.VOLUME_PRICE_CONTEXT,
            StateKeys.FUNDAMENTAL_DATA, StateKeys.RISK_DATA, StateKeys.NEWS_CONTEXT,
            StateKeys.MARKET_SENTIMENT_CONTEXT, StateKeys.SECTOR_CONTEXT, StateKeys.INDEX_TREND_CONTEXT,
            StateKeys.MACRO_NEWS_CONTEXT, StateKeys.RECALLED_MEMORIES,
            StateKeys.MARKET_REPORT, StateKeys.NEWS_REPORT, StateKeys.SOCIAL_REPORT,
            StateKeys.FUNDAMENTAL_REPORT, StateKeys.RESEARCH_DECISION, StateKeys.TRADE_DECISION,
            StateKeys.FINAL_DECISION, "debate_history_text", "analysis_date");

    private static final TemplateRenderer RENDERER = SaaStTemplateRenderer.builder()
            .startDelimiter("{{").endDelimiter("}}")
            .build();

    private PromptTemplates() {
    }

    /** 模板空缺 fail-fast：用户提示词只来自 DB 模板 */
    public static String render(String nodeKey, String template, Map<String, Object> data) {
        if (template == null || template.isBlank()) {
            throw new IllegalStateException(
                    "pipeline_node.user_prompt_template 未配置（nodeKey=" + nodeKey
                            + "），用户提示词由 DB 模板渲染，请为该节点补齐模板");
        }
        String rendered = RENDERER.apply(template, variables(data));
        // ST4 AutoIndentWriter 用系统行分隔符（Windows=\r\n）输出所有换行——归一为 \n
        // （值内 CRLF 一并被归一，纯提示词文本无行为影响）
        return rendered.replace("\r\n", "\n");
    }

    private static Map<String, Object> variables(Map<String, Object> data) {
        Map<String, Object> vars = new HashMap<>();
        for (Map.Entry<String, Object> e : data.entrySet()) {
            if (!(e.getValue() instanceof List)) {
                vars.put(e.getKey(), e.getValue());
            }
        }
        vars.put("debate_history_text", debateHistoryText(data));
        // 分析日期（analysis_time 的日期部分）：模板里做「分析日期：YYYY-MM-DD」标识用
        vars.put("analysis_date", analysisDate(data));
        // 裁定键缺失时渲染「（无）」（ST4 的 null= 选项被校验器误判不可用，见契约测试）
        vars.put("research_decision_or_empty", orEmpty(data, StateKeys.RESEARCH_DECISION));
        vars.put("trade_decision_or_empty", orEmpty(data, StateKeys.TRADE_DECISION));
        // 条件分节的前导换行统一用 {{nl}} 变量：ST4 对「if 块体的首个换行元素」在特定
        // 边界组合下会吞行（黑盒实证，规则不稳定），表达式开头的块体无此问题
        vars.put("nl", "\n");
        for (String key : OPTIONAL_KEYS) {
            vars.putIfAbsent(key, null);
        }
        return vars;
    }

    private static String orEmpty(Map<String, Object> data, String key) {
        Object v = data.get(key);
        return v != null ? v.toString() : "（无）";
    }

    /** List → "\n\n---\n\n" 分隔文本，空/缺省为 null */
    @SuppressWarnings("unchecked")
    private static String debateHistoryText(Map<String, Object> data) {
        Object history = data.get(StateKeys.DEBATE_HISTORY);
        if (history instanceof List<?> list && !list.isEmpty()) {
            return String.join("\n\n---\n\n", (List<String>) list);
        }
        return null;
    }

    /** 分析时间 → 日期字符串（YYYY-MM-DD）；时间缺失返回 null（模板渲染为空段） */
    private static String analysisDate(Map<String, Object> data) {
        Object time = data.get(StateKeys.ANALYSIS_TIME);
        if (time instanceof java.time.LocalDateTime ldt) {
            return ldt.toLocalDate().toString();
        }
        return time != null ? time.toString() : null;
    }
}
