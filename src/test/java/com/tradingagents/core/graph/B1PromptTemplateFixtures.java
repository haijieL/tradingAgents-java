package com.tradingagents.core.graph;

import java.util.Map;

/**
 * B1 模板 fixtures：8 个 contextType 的 user_prompt_template 权威文本。
 * db/11-prompt-templates.sql 的种子内容由此生成（生成器测试输出 SQL，防止手抄漂移）。
 *
 * 转译自原 DynamicPipelineAgent.buildUserPrompt（逐字节等价，已由回归测试锁定）：
 * - {{if(k)}}title\n\nvalue\n\n{{endif}} ≡ appendContext（值缺失整段跳过）
 * - 报告/裁定/记忆分段 ≡ analystReports/appendMemories（标题留在模板里）
 * - debate_history 是 List，经派生键 debate_history_text（"\n\n---\n\n" 分隔）消费
 * - 约束：ST4 的 null= 选项被校验器误判，模板不可使用（见契约测试）
 */
final class B1PromptTemplateFixtures {

    private B1PromptTemplateFixtures() {
    }

    static final String ANALYST_MARKET = """
            股票：{{stock_name}}（{{stock_code}}）

            {{if(kline_context)}}=== K线数据 ===

            {{kline_context}}

            {{endif}}{{if(technical_indicators)}}=== 技术指标 ===

            {{technical_indicators}}

            {{endif}}{{if(volume_price_context)}}=== 量价数据 ===

            {{volume_price_context}}

            {{endif}}{{if(fundamental_data)}}=== 估值参考(PE/PB/市值) ===

            {{fundamental_data}}

            {{endif}}""";

    static final String ANALYST_NEWS = """
            股票：{{stock_name}}（{{stock_code}}）

            {{if(news_context)}}=== 新闻数据 ===

            {{news_context}}

            {{endif}}请使用工具获取最新财联社快讯，结合以上新闻数据进行分析。
            """;

    static final String ANALYST_SOCIAL = """
            股票：{{stock_name}}（{{stock_code}}）

            {{if(market_sentiment_context)}}=== 市场情绪 ===

            {{market_sentiment_context}}

            {{endif}}{{if(sector_context)}}=== 板块数据 ===

            {{sector_context}}

            {{endif}}{{if(index_trend_context)}}=== 大盘指数走势 ===

            {{index_trend_context}}

            {{endif}}{{if(kline_context)}}=== K线数据 ===

            {{kline_context}}

            {{endif}}{{if(news_context)}}=== 新闻数据 ===

            {{news_context}}

            {{endif}}""";

    static final String ANALYST_FUNDAMENTAL = """
            股票：{{stock_name}}（{{stock_code}}）

            {{if(fundamental_data)}}=== 基本面数据 ===

            {{fundamental_data}}

            {{endif}}""";

    static final String DEBATE = """
            股票：{{stock_name}}（{{stock_code}}）

            === 四份独立研报 ===

            {{if(market_report)}}## 技术面分析
            {{market_report}}

            {{endif}}{{if(news_report)}}## 消息面分析
            {{news_report}}

            {{endif}}{{if(social_report)}}## 舆情分析
            {{social_report}}

            {{endif}}{{if(fundamental_report)}}## 基本面分析
            {{fundamental_report}}

            {{endif}}{{if(debate_history_text)}}{{nl}}=== 对方论点（请逐条反驳） ===

            {{debate_history_text}}{{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

            {{recalled_memories}}
            {{endif}}""";

    static final String DECISION = """
            股票：{{stock_name}}（{{stock_code}}）

            === 四份独立研报 ===

            {{if(market_report)}}## 技术面分析
            {{market_report}}

            {{endif}}{{if(news_report)}}## 消息面分析
            {{news_report}}

            {{endif}}{{if(social_report)}}## 舆情分析
            {{social_report}}

            {{endif}}{{if(fundamental_report)}}## 基本面分析
            {{fundamental_report}}

            {{endif}}{{if(debate_history_text)}}{{nl}}=== 多空双方论点 ===

            {{debate_history_text}}{{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

            {{recalled_memories}}
            {{endif}}""";

    static final String RISK = """
            股票：{{stock_name}}（{{stock_code}}）

            === 辩论裁定 ===

            {{research_decision_or_empty}}{{if(debate_history_text)}}{{nl}}{{nl}}=== 多空辩论记录 ===

            {{debate_history_text}}{{endif}}{{if(risk_data)}}{{nl}}{{nl}}=== 风控参考数据 ===

            {{risk_data}}

            {{endif}}{{if(kline_context)}}{{nl}}{{nl}}=== K线数据 ===

            {{kline_context}}

            {{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

            {{recalled_memories}}
            {{endif}}""";

    static final String CIO = """
            股票：{{stock_name}}（{{stock_code}}）

            === 辩论裁定 ===

            {{research_decision_or_empty}}

            === 风控审查意见 ===

            {{trade_decision_or_empty}}{{if(debate_history_text)}}{{nl}}{{nl}}=== 多空辩论记录 ===

            {{debate_history_text}}{{endif}}{{if(fundamental_data)}}{{nl}}{{nl}}=== 估值数据 ===

            {{fundamental_data}}

            {{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

            {{recalled_memories}}
            {{endif}}""";

    /** default 分支（TRADER 及未知 contextType） */
    static final String DEFAULT = """
            股票：{{stock_name}}（{{stock_code}}）

            {{if(market_report)}}## 技术面分析
            {{market_report}}

            {{endif}}{{if(news_report)}}## 消息面分析
            {{news_report}}

            {{endif}}{{if(social_report)}}## 舆情分析
            {{social_report}}

            {{endif}}{{if(fundamental_report)}}## 基本面分析
            {{fundamental_report}}

            {{endif}}{{if(research_decision)}}{{nl}}=== 辩论裁定 ===
            {{research_decision}}
            {{endif}}{{if(trade_decision)}}{{nl}}=== 风控审查 ===
            {{trade_decision}}
            {{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

            {{recalled_memories}}
            {{endif}}""";

    static final Map<String, String> BY_CONTEXT_TYPE = Map.of(
            "ANALYST_MARKET", ANALYST_MARKET,
            "ANALYST_NEWS", ANALYST_NEWS,
            "ANALYST_SOCIAL", ANALYST_SOCIAL,
            "ANALYST_FUNDAMENTAL", ANALYST_FUNDAMENTAL,
            "DEBATE", DEBATE,
            "DECISION", DECISION,
            "RISK", RISK,
            "CIO", CIO,
            "TRADER", DEFAULT,
            "CUSTOM", DEFAULT);
}
