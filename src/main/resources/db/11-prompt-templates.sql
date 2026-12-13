-- B1 prompt 模板化：pipeline_node.user_prompt_template 种子
-- 模板内容由 PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 程序化生成
-- （分析师模板为工具自查取数形态；改模板走 fixtures + 重跑生成器，
--   或运行期 PUT /api/pipeline/{id} 热更新）
-- 尚无对应节点的 contextType 模板（DEBATE/CIO）见 B1PromptTemplateFixtures，新增节点时取用

ALTER TABLE pipeline_node ADD COLUMN IF NOT EXISTS user_prompt_template TEXT;
COMMENT ON COLUMN pipeline_node.user_prompt_template IS '用户提示词模板（B1）：{{state_key}} 占位符，SaaStTemplateRenderer {{ }} 定界符渲染；派生键 debate_history_text/nl/research_decision_or_empty/trade_decision_or_empty/analysis_date；空=节点无法执行';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）
分析日期：{{analysis_date}}

请调用工具获取该股票的行情K线、技术指标与量价数据，并基于工具返回的真实数据完成技术面分析。
$tpl$ WHERE node_key = 'market_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）
分析日期：{{analysis_date}}

请调用工具获取该股票的个股新闻与宏观快讯，并基于工具返回的真实数据完成消息面分析。
$tpl$ WHERE node_key = 'news_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）
分析日期：{{analysis_date}}

请调用工具获取个股情绪、市场宽度、板块表现与大盘指数数据，并基于工具返回的真实数据完成市场情绪分析。
$tpl$ WHERE node_key = 'social_analyst';

UPDATE pipeline_node SET user_prompt_template = $tpl$股票：{{stock_name}}（{{stock_code}}）
分析日期：{{analysis_date}}

请调用工具获取该股票的估值与财务指标数据，并基于工具返回的真实数据完成基本面分析。
$tpl$ WHERE node_key = 'fundamental_analyst';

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

{{debate_history_text}}{{endif}}{{if(market_report)}}{{nl}}{{nl}}=== 技术面分析 ===

{{market_report}}

{{endif}}{{if(fundamental_report)}}{{nl}}{{nl}}=== 基本面分析 ===

{{fundamental_report}}

{{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

{{recalled_memories}}
{{endif}}$tpl$ WHERE node_key = 'risk_control';

