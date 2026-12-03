package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.KeyStrategy;

import java.util.Map;

/**
 * 单图 OverAllState 的键 schema：全部状态键常量 + 声明式 KeyStrategy。
 * 取代原 AgentState 手写 volatile 字段与 handleOutput 路由（Phase A SAA 化）。
 *
 * 键命名沿用原 contextData 既有键名（kline_context 等），节点输出键与
 * handleOutput 路由表一一对应；serializeState/restoreState 的快照 JSON
 * 键名（camelCase）不变，旧快照兼容。
 */
public final class StateKeys {

    private StateKeys() {}

    // ===== 输入 =====
    public static final String STOCK_CODE = "stock_code";
    public static final String STOCK_NAME = "stock_name";
    public static final String ANALYSIS_TIME = "analysis_time";
    public static final String ENABLED_AGENTS = "enabled_agents";

    // ===== 数据准备上下文（与原 contextData 键名一致） =====
    public static final String KLINE_CONTEXT = "kline_context";
    public static final String TECHNICAL_INDICATORS = "technical_indicators";
    public static final String VOLUME_PRICE_CONTEXT = "volume_price_context";
    public static final String FUNDAMENTAL_DATA = "fundamental_data";
    public static final String NEWS_CONTEXT = "news_context";
    public static final String MARKET_SENTIMENT_CONTEXT = "market_sentiment_context";
    public static final String SECTOR_CONTEXT = "sector_context";
    public static final String INDEX_TREND_CONTEXT = "index_trend_context";
    public static final String MACRO_NEWS_CONTEXT = "macro_news_context";
    public static final String RISK_DATA = "risk_data";
    public static final String RECALLED_MEMORIES = "recalled_memories";

    // ===== 节点输出（contextType → outputKey，原 handleOutput 路由表） =====
    public static final String MARKET_REPORT = "market_report";
    public static final String NEWS_REPORT = "news_report";
    public static final String SOCIAL_REPORT = "social_report";
    public static final String FUNDAMENTAL_REPORT = "fundamental_report";
    /** 辩手论点累积：每条为 "### 辩手名\n输出"，APPEND 策略（原 context key debate_history） */
    public static final String DEBATE_HISTORY = "debate_history";
    public static final String RESEARCH_DECISION = "research_decision";
    public static final String TRADE_DECISION = "trade_decision";
    public static final String FINAL_DECISION = "final_decision";
    /** 决策节点结构化输出附加键（原 context key） */
    public static final String TRADE_DECISION_DIRECTION = "trade_decision_direction";
    public static final String TRADE_DECISION_CONFIDENCE = "trade_decision_confidence";

    // ===== 编排（SAA 条件边驱动） =====
    public static final String DEBATE_ROUND = "debate_round";
    /** 断点续连入口路由：从第几个阶段（0-based）开始执行 */
    public static final String RESUME_STAGE = "resume_stage";

    // ===== 快照往返透传键（正常流程恒空，仅供旧快照 resume 后终稿回填，见 restoreState） =====
    public static final String BULL_ARGUMENTS = "bull_arguments";
    public static final String BEAR_ARGUMENTS = "bear_arguments";
    public static final String RISK_AGGRESSIVE_ARGS = "risk_aggressive_args";
    public static final String RISK_CONSERVATIVE_ARGS = "risk_conservative_args";
    public static final String RISK_NEUTRAL_ARGS = "risk_neutral_args";

    /** 唯一 APPEND 键：辩手论点累积；其余全部 REPLACE */
    private static final Map<String, KeyStrategy> SCHEMA = Map.ofEntries(
            Map.entry(STOCK_CODE, KeyStrategy.REPLACE),
            Map.entry(STOCK_NAME, KeyStrategy.REPLACE),
            Map.entry(ANALYSIS_TIME, KeyStrategy.REPLACE),
            Map.entry(ENABLED_AGENTS, KeyStrategy.REPLACE),
            Map.entry(KLINE_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(TECHNICAL_INDICATORS, KeyStrategy.REPLACE),
            Map.entry(VOLUME_PRICE_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(FUNDAMENTAL_DATA, KeyStrategy.REPLACE),
            Map.entry(NEWS_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(MARKET_SENTIMENT_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(SECTOR_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(INDEX_TREND_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(MACRO_NEWS_CONTEXT, KeyStrategy.REPLACE),
            Map.entry(RISK_DATA, KeyStrategy.REPLACE),
            Map.entry(RECALLED_MEMORIES, KeyStrategy.REPLACE),
            Map.entry(MARKET_REPORT, KeyStrategy.REPLACE),
            Map.entry(NEWS_REPORT, KeyStrategy.REPLACE),
            Map.entry(SOCIAL_REPORT, KeyStrategy.REPLACE),
            Map.entry(FUNDAMENTAL_REPORT, KeyStrategy.REPLACE),
            Map.entry(DEBATE_HISTORY, KeyStrategy.APPEND),
            Map.entry(RESEARCH_DECISION, KeyStrategy.REPLACE),
            Map.entry(TRADE_DECISION, KeyStrategy.REPLACE),
            Map.entry(FINAL_DECISION, KeyStrategy.REPLACE),
            Map.entry(TRADE_DECISION_DIRECTION, KeyStrategy.REPLACE),
            Map.entry(TRADE_DECISION_CONFIDENCE, KeyStrategy.REPLACE),
            Map.entry(DEBATE_ROUND, KeyStrategy.REPLACE),
            Map.entry(RESUME_STAGE, KeyStrategy.REPLACE),
            Map.entry(BULL_ARGUMENTS, KeyStrategy.REPLACE),
            Map.entry(BEAR_ARGUMENTS, KeyStrategy.REPLACE),
            Map.entry(RISK_AGGRESSIVE_ARGS, KeyStrategy.REPLACE),
            Map.entry(RISK_CONSERVATIVE_ARGS, KeyStrategy.REPLACE),
            Map.entry(RISK_NEUTRAL_ARGS, KeyStrategy.REPLACE));

    /** 声明式状态 schema：整图共用（fork 分支写入在 join 处按此合并回顶层） */
    public static Map<String, KeyStrategy> schema() {
        return SCHEMA;
    }

    public static String str(Map<String, Object> data, String key) {
        Object v = data.get(key);
        return v != null ? v.toString() : null;
    }
}
