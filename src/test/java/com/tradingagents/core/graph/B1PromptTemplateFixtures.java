package com.tradingagents.core.graph;

import java.util.Map;

/**
 * B1 模板 fixtures：8 个 contextType 的 user_prompt_template 权威文本。
 * db/01-init.sql 末尾标记段的模板正文由此生成（PromptTemplateSqlGeneratorTest
 * 程序化拼接，防止手抄漂移）。
 *
 * 分析师四模板为工具自查取数形态：只携带股票标识与任务指令，数据由节点
 * 绑定的工具（pipeline_node.tool_keys）在模型循环中获取，不注入预取上下文。
 * DEBATE/DECISION/CIO/TRADER 沿用上下文注入形态（回归测试逐字节锁定）：
 * - {{if(k)}}title\n\nvalue\n\n{{endif}} ≡ appendContext（值缺失整段跳过）
 * - 报告/裁定/记忆分段 ≡ analystReports/appendMemories（标题留在模板里）
 * - debate_history 是 List，经派生键 debate_history_text（"\n\n---\n\n" 分隔）消费
 * - 风控研报分段以 {{nl}} 起头规避 ST4 吞行（表达式开头的块体无此问题）
 * - 约束：ST4 的 null= 选项被校验器误判，模板不可使用（见契约测试）
 */
final class B1PromptTemplateFixtures {

    private B1PromptTemplateFixtures() {
    }

    static final String ANALYST_MARKET = """
            股票：{{stock_name}}（{{stock_code}}）
            分析日期：{{analysis_date}}

            请调用工具获取该股票的行情K线、技术指标与量价数据，并基于工具返回的真实数据完成技术面分析。
            """;

    static final String ANALYST_NEWS = """
            股票：{{stock_name}}（{{stock_code}}）
            分析日期：{{analysis_date}}

            请调用工具获取该股票的个股新闻与宏观快讯，并基于工具返回的真实数据完成消息面分析。
            """;

    static final String ANALYST_SOCIAL = """
            股票：{{stock_name}}（{{stock_code}}）
            分析日期：{{analysis_date}}

            请调用工具获取个股情绪、市场宽度、板块表现与大盘指数数据，并基于工具返回的真实数据完成市场情绪分析。
            """;

    static final String ANALYST_FUNDAMENTAL = """
            股票：{{stock_name}}（{{stock_code}}）
            分析日期：{{analysis_date}}

            请调用工具获取该股票的估值与财务指标数据，并基于工具返回的真实数据完成基本面分析。
            """;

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

            {{debate_history_text}}{{endif}}{{if(trade_decision)}}{{nl}}{{nl}}=== 交易员的交易计划（待你裁定） ==={{nl}}{{trade_decision}}{{endif}}{{if(market_report)}}{{nl}}{{nl}}=== 技术面分析 ===

            {{market_report}}

            {{endif}}{{if(fundamental_report)}}{{nl}}{{nl}}=== 基本面分析 ===

            {{fundamental_report}}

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
