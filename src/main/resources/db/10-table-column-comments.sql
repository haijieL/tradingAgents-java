-- 10-table-column-comments.sql
-- 其余全部表补字段注解: COMMENT ON TABLE/COLUMN (K线三表已由 09 覆盖, 此处不重复)
-- 字段语义逐列核对过实体类与调用链 (PipelineNode/DynamicPipelineAgent/AnalysisService/
-- AgentModelConfigService/AgentMemoryService/MarketSentimentDaily/TradeOrder 等)
-- 幂等脚本: COMMENT ON重复执行只是覆盖注释, 无副作用; docker-entrypoint-initdb.d 按文件名
--           顺序自动执行(新库), 已初始化的库手动 psql -f 执行一次即可
-- 注意: 本文件为UTF-8编码, Windows GBK控制台用psql -f执行前须让客户端按UTF-8读取
--       (脚本内已SET client_encoding, 必要时环境变量PGCLIENTENCODING=UTF8)

SET client_encoding = 'UTF8';

-- ===== 股票基础信息 =====
COMMENT ON TABLE  stock_info        IS '股票基础信息';
COMMENT ON COLUMN stock_info.code       IS '股票代码 (6位数字, 如 600519, 主键)';
COMMENT ON COLUMN stock_info.name       IS '股票名称';
COMMENT ON COLUMN stock_info.market     IS '交易所市场: SH=上海 / SZ=深圳';
COMMENT ON COLUMN stock_info.industry   IS '所属行业';
COMMENT ON COLUMN stock_info.list_date  IS '上市日期';
COMMENT ON COLUMN stock_info.created_at IS '入库时间';

-- ===== 分析报告 =====
COMMENT ON TABLE  analysis_report             IS '分析报告 (每次完整分析的各Agent输出 + 断点续连快照)';
COMMENT ON COLUMN analysis_report.id                IS '报告ID (trade_order.analysis_id 外键关联)';
COMMENT ON COLUMN analysis_report.stock_code        IS '股票代码';
COMMENT ON COLUMN analysis_report.stock_name        IS '股票名称 (分析过程中回填)';
COMMENT ON COLUMN analysis_report.created_at        IS '创建时间';
COMMENT ON COLUMN analysis_report.duration_ms       IS '全流程耗时 (毫秒)';
COMMENT ON COLUMN analysis_report.market_report     IS '技术面分析师报告 (context=ANALYST_MARKET)';
COMMENT ON COLUMN analysis_report.news_report       IS '消息面分析师报告 (context=ANALYST_NEWS)';
COMMENT ON COLUMN analysis_report.social_report     IS '情绪面分析师报告 (context=ANALYST_SOCIAL)';
COMMENT ON COLUMN analysis_report.fundamental_report IS '基本面分析师报告 (context=ANALYST_FUNDAMENTAL)';
COMMENT ON COLUMN analysis_report.bull_arguments    IS '多空辩论记录 (debate_history 全文, 按轮次含多/空各方论点)';
COMMENT ON COLUMN analysis_report.bear_arguments    IS '空头论点汇总 (轮次间---分隔; 现行DEBATE流程下恒为空, 辩论文本并入 bull_arguments)';
COMMENT ON COLUMN analysis_report.research_decision IS '投资决策 (context=DECISION 节点输出)';
COMMENT ON COLUMN analysis_report.trade_decision    IS '风控审查意见 (TRADER 节点先写入交易计划, RISK 节点输出覆盖)';
COMMENT ON COLUMN analysis_report.risk_debate       IS '风控阶段辩论记录 (激进/保守/中性三方按轮次)';
COMMENT ON COLUMN analysis_report.final_decision    IS '最终交易决策 (风控主席裁决)';
COMMENT ON COLUMN analysis_report.recalled_memories IS '分析前召回的历史经验记忆 (PgVector 语义检索结果)';
COMMENT ON COLUMN analysis_report.model_provider    IS '使用的模型提供商';
COMMENT ON COLUMN analysis_report.quick_model       IS '快速模型名';
COMMENT ON COLUMN analysis_report.deep_model        IS '深度模型名';
COMMENT ON COLUMN analysis_report.total_tokens      IS '全流程消耗 token 数';
COMMENT ON COLUMN analysis_report.status            IS '执行状态: RUNNING / COMPLETED / FAILED / INTERRUPTED';
COMMENT ON COLUMN analysis_report.stage             IS '断点续连-当前执行到的阶段 node_key (非终态时有效)';
COMMENT ON COLUMN analysis_report.state_snapshot    IS '断点续连-AgentState 中间结果 JSON 快照 (完成时清空)';

-- ===== Agent记忆 (PgVector, 旧设计) =====
COMMENT ON TABLE  agent_memory            IS 'Agent经验记忆表 (旧设计: 情境/教训两层记忆; 现实现改经 Spring AI PgVector 写 vector_store 表, 本表已无代码写入)';
COMMENT ON COLUMN agent_memory.id          IS '记忆ID';
COMMENT ON COLUMN agent_memory.agent_type  IS 'Agent类型: BULL / BEAR / TRADER / RISK_MANAGER';
COMMENT ON COLUMN agent_memory.stock_code  IS '股票代码';
COMMENT ON COLUMN agent_memory.situation   IS '当时情境描述 (向量召回的语义锚点)';
COMMENT ON COLUMN agent_memory.decision    IS '做出的决策';
COMMENT ON COLUMN agent_memory.outcome     IS '实际结果 (盈利/亏损/原因)';
COMMENT ON COLUMN agent_memory.lesson      IS '反思总结 (可跨股票迁移的教训)';
COMMENT ON COLUMN agent_memory.embedding   IS '情境文本向量嵌入 (pgvector 1024维, HNSW 余弦索引)';
COMMENT ON COLUMN agent_memory.created_at  IS '入库时间';

-- ===== 模拟交易 =====
COMMENT ON TABLE  trading_account       IS '模拟交易账户';
COMMENT ON COLUMN trading_account.id        IS '账户ID';
COMMENT ON COLUMN trading_account.name      IS '账户名称';
COMMENT ON COLUMN trading_account.balance   IS '可用资金余额 (元, 模拟盘初始100万)';
COMMENT ON COLUMN trading_account.frozen    IS '冻结资金 (元)';
COMMENT ON COLUMN trading_account.created_at IS '开户时间';

COMMENT ON TABLE  trade_order            IS '模拟交易订单记录';
COMMENT ON COLUMN trade_order.id          IS '订单ID';
COMMENT ON COLUMN trade_order.account_id  IS '所属账户 (trading_account.id)';
COMMENT ON COLUMN trade_order.stock_code  IS '股票代码';
COMMENT ON COLUMN trade_order.direction   IS '买卖方向: BUY / SELL';
COMMENT ON COLUMN trade_order.price       IS '成交价格 (元)';
COMMENT ON COLUMN trade_order.quantity    IS '成交数量 (股)';
COMMENT ON COLUMN trade_order.amount      IS '成交金额 (元, 默认 price×quantity)';
COMMENT ON COLUMN trade_order.status      IS '订单状态 (默认 FILLED, 模拟盘即时成交)';
COMMENT ON COLUMN trade_order.analysis_id IS '来源分析报告 (analysis_report.id, 可空)';
COMMENT ON COLUMN trade_order.remark      IS '备注';
COMMENT ON COLUMN trade_order.created_at  IS '下单时间';

COMMENT ON TABLE  trade_position          IS '当前持仓';
COMMENT ON COLUMN trade_position.id         IS '持仓ID';
COMMENT ON COLUMN trade_position.account_id IS '所属账户 (trading_account.id)';
COMMENT ON COLUMN trade_position.stock_code IS '股票代码 (与 account_id 联合唯一)';
COMMENT ON COLUMN trade_position.quantity   IS '持股数量 (股)';
COMMENT ON COLUMN trade_position.avg_cost   IS '摊薄成本价 (元)';
COMMENT ON COLUMN trade_position.updated_at IS '最后变动时间';

-- ===== 模型提供商 =====
COMMENT ON TABLE  model_provider            IS '模型提供商配置';
COMMENT ON COLUMN model_provider.id              IS '提供商ID (agent_config.provider_id / pipeline_node.provider_id 关联)';
COMMENT ON COLUMN model_provider.name            IS '显示名称';
COMMENT ON COLUMN model_provider.type            IS '提供商类型: openai(兼容接口) / ollama';
COMMENT ON COLUMN model_provider.base_url        IS 'API完整根地址 (OpenAI兼容接口必须含 /v1, 如 .../compatible-mode/v1)';
COMMENT ON COLUMN model_provider.api_key_env_var IS 'API Key 的环境变量名 (不存明文)';
COMMENT ON COLUMN model_provider.model_name      IS '该提供商默认模型名';
COMMENT ON COLUMN model_provider.created_at      IS '创建时间';
COMMENT ON COLUMN model_provider.updated_at      IS '更新时间';

-- ===== Agent模型配置 =====
COMMENT ON TABLE  agent_config                 IS 'Agent模型配置 (按 agent 覆盖模型路由; 编排已改由 pipeline_node 决定)';
COMMENT ON COLUMN agent_config.id                IS '配置ID';
COMMENT ON COLUMN agent_config.agent_id          IS 'Agent标识 (唯一; ''__global__'' 行=全局默认)';
COMMENT ON COLUMN agent_config.display_name      IS '显示名称';
COMMENT ON COLUMN agent_config.provider_id       IS '模型提供商 (model_provider.id), 空=跟随全局默认';
COMMENT ON COLUMN agent_config.model_name        IS '模型名覆盖, 空=用提供商默认';
COMMENT ON COLUMN agent_config.execution_order   IS '执行顺序 (现仅用于配置列表展示排序)';
COMMENT ON COLUMN agent_config.is_deep           IS '是否深度模型 (遗留字段, 当前代码未读取)';

-- ===== 市场情绪 =====
COMMENT ON TABLE  market_sentiment_daily              IS '每日市场情绪 (全市场涨跌家数统计缓存)';
COMMENT ON COLUMN market_sentiment_daily.id                      IS '记录ID';
COMMENT ON COLUMN market_sentiment_daily.trade_date              IS '交易日期 (唯一)';
COMMENT ON COLUMN market_sentiment_daily.up_count                IS '上涨家数';
COMMENT ON COLUMN market_sentiment_daily.down_count              IS '下跌家数';
COMMENT ON COLUMN market_sentiment_daily.flat_count              IS '平盘家数';
COMMENT ON COLUMN market_sentiment_daily.limit_up_count          IS '涨停家数';
COMMENT ON COLUMN market_sentiment_daily.limit_down_count        IS '跌停家数';
COMMENT ON COLUMN market_sentiment_daily.up_down_ratio           IS '涨跌比 (上涨家数/下跌家数)';
COMMENT ON COLUMN market_sentiment_daily.median_change_pct       IS '全市场中位涨跌幅 (%)';
COMMENT ON COLUMN market_sentiment_daily.total_amount_yi         IS '两市总成交额 (亿元)';
COMMENT ON COLUMN market_sentiment_daily.sentiment_level         IS '情绪分级: PANIC / COLD / NEUTRAL / WARM / EUPHORIC';
COMMENT ON COLUMN market_sentiment_daily.consecutive_panic_days  IS '连续恐慌天数';
COMMENT ON COLUMN market_sentiment_daily.consecutive_euphoric_days IS '连续亢奋天数';

-- ===== 对话 =====
COMMENT ON TABLE  chat_session             IS '投研顾问对话会话';
COMMENT ON COLUMN chat_session.id         IS '会话ID (chat_message.session_id 关联)';
COMMENT ON COLUMN chat_session.title      IS '会话标题';
COMMENT ON COLUMN chat_session.created_at IS '创建时间';
COMMENT ON COLUMN chat_session.updated_at IS '最后活跃时间';

COMMENT ON TABLE  chat_message            IS '对话消息';
COMMENT ON COLUMN chat_message.id         IS '消息ID';
COMMENT ON COLUMN chat_message.session_id IS '所属会话 (chat_session.id, 级联删除)';
COMMENT ON COLUMN chat_message.role       IS '消息角色: user / assistant';
COMMENT ON COLUMN chat_message.content    IS '消息内容';
COMMENT ON COLUMN chat_message.created_at IS '发送时间';

-- ===== 动态流水线编排 =====
COMMENT ON TABLE  pipeline_node             IS '动态流水线编排 (每次分析重读建图, 支持热更新)';
COMMENT ON COLUMN pipeline_node.id              IS '节点ID';
COMMENT ON COLUMN pipeline_node.node_key        IS '节点唯一标识 (AgentNode ID, 如 market_analyst / investment_decision)';
COMMENT ON COLUMN pipeline_node.display_name    IS '显示名称 (SSE 事件与前端展示)';
COMMENT ON COLUMN pipeline_node.context_type    IS '上下文路由: ANALYST_MARKET/ANALYST_NEWS/ANALYST_SOCIAL/ANALYST_FUNDAMENTAL/DEBATE/DECISION/TRADER/RISK, 决定注入数据与输出去向 (DynamicPipelineAgent)';
COMMENT ON COLUMN pipeline_node.system_prompt   IS '系统提示词 (可表内热改)';
COMMENT ON COLUMN pipeline_node.stage_order     IS '阶段序号 (相同值并行执行, 不同值按序串行)';
COMMENT ON COLUMN pipeline_node.position_in_stage IS '阶段内显示排序 (不影响执行)';
COMMENT ON COLUMN pipeline_node.provider_id     IS '模型提供商 (model_provider.id, 空=跟随全局)';
COMMENT ON COLUMN pipeline_node.model_name      IS '模型名 (空=provider默认)';
COMMENT ON COLUMN pipeline_node.enabled         IS '是否启用 (false 不进图)';
COMMENT ON COLUMN pipeline_node.stage_type      IS '阶段类型: AUTO=自动(单节点串行/多节点并行) / DEBATE=多空辩论(条件边轮转)';
COMMENT ON COLUMN pipeline_node.debate_rounds   IS '辩论轮数 (仅 stage_type=DEBATE 生效)';
