-- B1 prompt 模板化：pipeline_node.user_prompt_template 种子
-- 模板内容由 PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 程序化生成
-- （fixtures 与 PromptTemplatesRegressionTest 的字节级回归绑定，勿手工编辑本文件的模板正文；
--   改模板走 fixtures + 重跑生成器，或运行期 PUT /api/pipeline/{id} 热更新）
-- 尚无对应节点的 contextType 模板（DEBATE/CIO）见 B1PromptTemplateFixtures，新增节点时取用

ALTER TABLE pipeline_node ADD COLUMN IF NOT EXISTS user_prompt_template TEXT;
COMMENT ON COLUMN pipeline_node.user_prompt_template IS '用户提示词模板（B1）：{{state_key}} 占位符，SaaStTemplateRenderer {{ }} 定界符渲染；派生键 debate_history_text/nl/research_decision_or_empty/trade_decision_or_empty；空=节点无法执行';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

{{if(kline_context)}}=== K线数据 ===

{{kline_context}}

{{endif}}{{if(technical_indicators)}}=== 技术指标 ===

{{technical_indicators}}

{{endif}}{{if(volume_price_context)}}=== 量价数据 ===

{{volume_price_context}}

{{endif}}{{if(fundamental_data)}}=== 估值参考(PE/PB/市值) ===

{{fundamental_data}}

{{endif}}$tpl$ WHERE node_key = 'market_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

{{if(news_context)}}=== 新闻数据 ===

{{news_context}}

{{endif}}请使用工具获取最新财联社快讯，结合以上新闻数据进行分析。
$tpl$ WHERE node_key = 'news_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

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

{{endif}}$tpl$ WHERE node_key = 'social_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

{{if(fundamental_data)}}=== 基本面数据 ===

{{fundamental_data}}

{{endif}}$tpl$ WHERE node_key = 'fundamental_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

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
{{endif}}$tpl$ WHERE node_key = 'investment_decision';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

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
{{endif}}$tpl$ WHERE node_key = 'trader';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）

=== 辩论裁定 ===

{{research_decision_or_empty}}{{if(debate_history_text)}}{{nl}}{{nl}}=== 多空辩论记录 ===

{{debate_history_text}}{{endif}}{{if(risk_data)}}{{nl}}{{nl}}=== 风控参考数据 ===

{{risk_data}}

{{endif}}{{if(kline_context)}}{{nl}}{{nl}}=== K线数据 ===

{{kline_context}}

{{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

{{recalled_memories}}
{{endif}}$tpl$ WHERE node_key = 'risk_control';

