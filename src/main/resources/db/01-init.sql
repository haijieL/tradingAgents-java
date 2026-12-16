-- TradingAgents Java - 数据库终态基线（全新库单文件初始化）
-- TimescaleDB (PG16) + PgVector
--
-- 用法:
--   全新库: psql -f 本文件一次执行到位（docker-entrypoint-initdb.d 首启自动按序执行）;
--   已初始化的库: 无需重放。后续表结构增量以 db/NN-xxx.sql（02 起）顺延编号追加。
--   全文件幂等: CREATE/INDEX/列均为 IF NOT EXISTS 形态, 种子 INSERT 带 ON CONFLICT DO NOTHING,
--               重复执行无副作用。
-- 维护约定: 末尾标记段（节点提示词/工具绑定种子）由 PromptTemplateSqlGeneratorTest 从
--           B1PromptTemplateFixtures 程序化生成，勿手工编辑标记段内文本；
--           改模板走 fixtures + 重跑生成器，或运行期 PUT /api/pipeline/{id} 热更新。

SET client_encoding = 'UTF8';

-- 启用扩展
CREATE EXTENSION IF NOT EXISTS timescaledb;
CREATE EXTENSION IF NOT EXISTS vector;

-- ===== 股票基础信息 =====
CREATE TABLE IF NOT EXISTS stock_info (
    code        VARCHAR(10) PRIMARY KEY,
    name        VARCHAR(50) NOT NULL,
    market      VARCHAR(5)  NOT NULL DEFAULT 'SH',  -- SH/SZ
    industry    VARCHAR(50),
    list_date   DATE,
    created_at  TIMESTAMP   DEFAULT NOW()
);
COMMENT ON TABLE  stock_info        IS '股票基础信息';
COMMENT ON COLUMN stock_info.code       IS '股票代码 (6位数字, 如 600519, 主键)';
COMMENT ON COLUMN stock_info.name       IS '股票名称';
COMMENT ON COLUMN stock_info.market     IS '交易所市场: SH=上海 / SZ=深圳';
COMMENT ON COLUMN stock_info.industry   IS '所属行业';
COMMENT ON COLUMN stock_info.list_date  IS '上市日期';
COMMENT ON COLUMN stock_info.created_at IS '入库时间';

-- ===== K线数据 (TimescaleDB hypertable) =====
CREATE TABLE IF NOT EXISTS kline_daily (
    code        VARCHAR(10) NOT NULL,
    trade_date  DATE        NOT NULL,
    open        NUMERIC(10,3),
    high        NUMERIC(10,3),
    low         NUMERIC(10,3),
    close       NUMERIC(10,3),
    volume      BIGINT,
    amount      NUMERIC(18,3),
    amplitude   NUMERIC(12,3),
    change_pct  NUMERIC(12,3),
    change_amt  NUMERIC(10,3),
    turnover    NUMERIC(12,3),
    PRIMARY KEY (code, trade_date)
);
SELECT create_hypertable('kline_daily', 'trade_date', if_not_exists => TRUE, migrate_data => TRUE);
COMMENT ON TABLE  kline_daily IS '日K线数据 (TimescaleDB hypertable)';
COMMENT ON COLUMN kline_daily.code       IS '股票代码';
COMMENT ON COLUMN kline_daily.trade_date IS '交易日期';
COMMENT ON COLUMN kline_daily.open       IS '开盘价 (元)';
COMMENT ON COLUMN kline_daily.high       IS '最高价 (元)';
COMMENT ON COLUMN kline_daily.low        IS '最低价 (元)';
COMMENT ON COLUMN kline_daily.close      IS '收盘价 (元)';
COMMENT ON COLUMN kline_daily.volume     IS '成交量 (手)';
COMMENT ON COLUMN kline_daily.amount     IS '成交额 (元)';
COMMENT ON COLUMN kline_daily.amplitude  IS '振幅 (%)';
COMMENT ON COLUMN kline_daily.change_pct IS '涨跌幅 (%)';
COMMENT ON COLUMN kline_daily.change_amt IS '涨跌额 (元)';
COMMENT ON COLUMN kline_daily.turnover   IS '换手率 (%)';

-- ===== 周K线数据 =====
CREATE TABLE IF NOT EXISTS kline_weekly (
    code        VARCHAR(10) NOT NULL,
    trade_date  DATE        NOT NULL,
    open        NUMERIC(10,3),
    high        NUMERIC(10,3),
    low         NUMERIC(10,3),
    close       NUMERIC(10,3),
    volume      BIGINT,
    amount      NUMERIC(18,3),
    amplitude   NUMERIC(12,3),
    change_pct  NUMERIC(12,3),
    change_amt  NUMERIC(10,3),
    turnover    NUMERIC(12,3),
    PRIMARY KEY (code, trade_date)
);
SELECT create_hypertable('kline_weekly', 'trade_date', if_not_exists => TRUE, migrate_data => TRUE);
COMMENT ON TABLE  kline_weekly IS '周K线数据 (TimescaleDB hypertable)';
COMMENT ON COLUMN kline_weekly.code       IS '股票代码';
COMMENT ON COLUMN kline_weekly.trade_date IS '周起始日期';
COMMENT ON COLUMN kline_weekly.open       IS '开盘价 (元)';
COMMENT ON COLUMN kline_weekly.high       IS '最高价 (元)';
COMMENT ON COLUMN kline_weekly.low        IS '最低价 (元)';
COMMENT ON COLUMN kline_weekly.close      IS '收盘价 (元)';
COMMENT ON COLUMN kline_weekly.volume     IS '成交量 (手)';
COMMENT ON COLUMN kline_weekly.amount     IS '成交额 (元)';
COMMENT ON COLUMN kline_weekly.amplitude  IS '振幅 (%)';
COMMENT ON COLUMN kline_weekly.change_pct IS '涨跌幅 (%)';
COMMENT ON COLUMN kline_weekly.change_amt IS '涨跌额 (元)';
COMMENT ON COLUMN kline_weekly.turnover   IS '换手率 (%)';

-- ===== 月K线数据 =====
CREATE TABLE IF NOT EXISTS kline_monthly (
    code        VARCHAR(10) NOT NULL,
    trade_date  DATE        NOT NULL,
    open        NUMERIC(10,3),
    high        NUMERIC(10,3),
    low         NUMERIC(10,3),
    close       NUMERIC(10,3),
    volume      BIGINT,
    amount      NUMERIC(18,3),
    amplitude   NUMERIC(12,3),
    change_pct  NUMERIC(12,3),
    change_amt  NUMERIC(10,3),
    turnover    NUMERIC(12,3),
    PRIMARY KEY (code, trade_date)
);
SELECT create_hypertable('kline_monthly', 'trade_date', if_not_exists => TRUE, migrate_data => TRUE);
COMMENT ON TABLE  kline_monthly IS '月K线数据 (TimescaleDB hypertable)';
COMMENT ON COLUMN kline_monthly.code       IS '股票代码';
COMMENT ON COLUMN kline_monthly.trade_date IS '月起始日期';
COMMENT ON COLUMN kline_monthly.open       IS '开盘价 (元)';
COMMENT ON COLUMN kline_monthly.high       IS '最高价 (元)';
COMMENT ON COLUMN kline_monthly.low        IS '最低价 (元)';
COMMENT ON COLUMN kline_monthly.close      IS '收盘价 (元)';
COMMENT ON COLUMN kline_monthly.volume     IS '成交量 (手)';
COMMENT ON COLUMN kline_monthly.amount     IS '成交额 (元)';
COMMENT ON COLUMN kline_monthly.amplitude  IS '振幅 (%)';
COMMENT ON COLUMN kline_monthly.change_pct IS '涨跌幅 (%)';
COMMENT ON COLUMN kline_monthly.change_amt IS '涨跌额 (元)';
COMMENT ON COLUMN kline_monthly.turnover   IS '换手率 (%)';

-- ===== 分析报告 =====
CREATE TABLE IF NOT EXISTS analysis_report (
    id              BIGSERIAL PRIMARY KEY,
    stock_code      VARCHAR(10) NOT NULL,
    stock_name      VARCHAR(50),
    created_at      TIMESTAMP DEFAULT NOW(),
    duration_ms     BIGINT,
    -- 各Agent输出 (JSON)
    market_report   TEXT,
    news_report     TEXT,
    social_report   TEXT,
    fundamental_report TEXT,
    bull_arguments  TEXT,
    bear_arguments  TEXT,
    research_decision TEXT,
    trade_decision  TEXT,
    risk_debate     TEXT,
    final_decision  TEXT,
    -- 元数据
    model_provider  VARCHAR(30),
    quick_model     VARCHAR(50),
    deep_model      VARCHAR(50),
    total_tokens    INTEGER DEFAULT 0,
    -- 断点续连
    status          VARCHAR(20) DEFAULT 'RUNNING',
    stage           VARCHAR(50),
    state_snapshot  TEXT,
    graph_fingerprint VARCHAR(64),
    -- RAG经验记忆
    recalled_memories TEXT
);
CREATE INDEX IF NOT EXISTS idx_report_stock ON analysis_report(stock_code, created_at DESC);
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
COMMENT ON COLUMN analysis_report.graph_fingerprint IS '建图拓扑指纹（GraphFingerprint：SHA-256 hex64 over StageSpec 列表）；resume 前与当前建图重算值比对，不一致拒绝续跑（native 轨护栏）';

-- ===== Agent记忆 (PgVector) =====
CREATE TABLE IF NOT EXISTS agent_memory (
    id          BIGSERIAL PRIMARY KEY,
    agent_type  VARCHAR(30) NOT NULL,       -- BULL/BEAR/TRADER/RISK_MANAGER
    stock_code  VARCHAR(10),
    situation   TEXT NOT NULL,              -- 当时的情境描述
    decision    TEXT NOT NULL,              -- 做出的决策
    outcome     TEXT,                       -- 结果 (盈利/亏损/原因)
    lesson      TEXT,                       -- 反思总结
    embedding   vector(1024),               -- 向量嵌入
    created_at  TIMESTAMP DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_memory_agent ON agent_memory(agent_type);
CREATE INDEX IF NOT EXISTS idx_memory_embedding ON agent_memory USING hnsw (embedding vector_cosine_ops);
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
CREATE TABLE IF NOT EXISTS trading_account (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(50) DEFAULT '默认账户',
    balance     NUMERIC(15,2) DEFAULT 1000000.00,
    frozen      NUMERIC(15,2) DEFAULT 0,
    created_at  TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS trade_order (
    id              BIGSERIAL PRIMARY KEY,
    account_id      BIGINT NOT NULL REFERENCES trading_account(id),
    stock_code      VARCHAR(10) NOT NULL,
    direction       VARCHAR(4) NOT NULL,    -- BUY/SELL
    price           NUMERIC(10,3) NOT NULL,
    quantity        INTEGER NOT NULL,
    amount          NUMERIC(15,2),
    status          VARCHAR(10) DEFAULT 'FILLED',
    analysis_id     BIGINT REFERENCES analysis_report(id),
    remark          VARCHAR(200),
    created_at      TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS trade_position (
    id              BIGSERIAL PRIMARY KEY,
    account_id      BIGINT NOT NULL REFERENCES trading_account(id),
    stock_code      VARCHAR(10) NOT NULL,
    quantity        INTEGER NOT NULL DEFAULT 0,
    avg_cost        NUMERIC(10,3),
    updated_at      TIMESTAMP DEFAULT NOW(),
    UNIQUE(account_id, stock_code)
);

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

-- 插入默认账户
INSERT INTO trading_account (name, balance) VALUES ('默认账户', 1000000.00)
ON CONFLICT DO NOTHING;

-- ===== 模型提供商 =====
CREATE TABLE IF NOT EXISTS model_provider (
    id              BIGSERIAL PRIMARY KEY,
    name            VARCHAR(50) NOT NULL,
    type            VARCHAR(20) NOT NULL,       -- ollama / openai
    base_url        VARCHAR(500),
    api_key_env_var VARCHAR(100),
    model_name      VARCHAR(100) NOT NULL,
    created_at      TIMESTAMP DEFAULT NOW(),
    updated_at      TIMESTAMP DEFAULT NOW()
);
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
CREATE TABLE IF NOT EXISTS agent_config (
    id              BIGSERIAL PRIMARY KEY,
    agent_id        VARCHAR(50) NOT NULL,
    display_name    VARCHAR(50) NOT NULL,
    provider_id     VARCHAR(50),                -- model_provider.id 或 'ollama'，空=跟随全局
    model_name      VARCHAR(100),               -- 可选模型覆盖，空=用提供商默认
    execution_order INTEGER DEFAULT 0,
    is_deep         BOOLEAN DEFAULT FALSE,
    UNIQUE(agent_id)
);
COMMENT ON TABLE  agent_config                 IS 'Agent模型配置 (按 agent 覆盖模型路由; 编排已改由 pipeline_node 决定)';
COMMENT ON COLUMN agent_config.id                IS '配置ID';
COMMENT ON COLUMN agent_config.agent_id          IS 'Agent标识 (唯一; ''__global__'' 行=全局默认)';
COMMENT ON COLUMN agent_config.display_name      IS '显示名称';
COMMENT ON COLUMN agent_config.provider_id       IS '模型提供商 (model_provider.id), 空=跟随全局默认';
COMMENT ON COLUMN agent_config.model_name        IS '模型名覆盖, 空=用提供商默认';
COMMENT ON COLUMN agent_config.execution_order   IS '执行顺序 (现仅用于配置列表展示排序)';
COMMENT ON COLUMN agent_config.is_deep           IS '是否深度模型 (遗留字段, 当前代码未读取)';

-- 插入默认 Agent 配置（种子终态: 四分析师/辩论/决策/风控/顾问, 执行顺序仅用于列表展示排序）
INSERT INTO agent_config (agent_id, display_name, provider_id, model_name, execution_order, is_deep) VALUES
    ('market_analyst', '技术面分析师', '', '', 1, false),
    ('news_analyst', '消息面分析师', '', '', 2, false),
    ('social_analyst', '舆情分析师', '', '', 3, false),
    ('fundamental_analyst', '基本面分析师', '', '', 4, false),
    ('bull_researcher', '多头研究员', '', '', 5, false),
    ('bear_researcher', '空头研究员', '', '', 6, false),
    ('research_manager', '研究主管', '', '', 7, true),
    ('investment_decision', '投资决策', '', '', 5, true),
    ('trader', '交易员', '', '', 6, true),
    ('risk_control', '风控决策', '', '', 7, true),
    ('risk_aggressive', '激进风控', '', '', 9, false),
    ('risk_conservative', '保守风控', '', '', 10, false),
    ('risk_neutral', '中性风控', '', '', 11, false),
    ('risk_manager', '风控主席', '', '', 12, true),
    ('advisor', '投研顾问', '', '', 8, true)
ON CONFLICT (agent_id) DO NOTHING;

-- 插入全局默认配置 (agent_id = '__global__')
INSERT INTO agent_config (agent_id, display_name, provider_id, model_name)
VALUES ('__global__', '全局默认', 'ollama', '')
ON CONFLICT (agent_id) DO NOTHING;

-- ===== 市场情绪 (每日涨跌家数统计缓存) =====
CREATE TABLE IF NOT EXISTS market_sentiment_daily (
    id                      BIGSERIAL PRIMARY KEY,
    trade_date              DATE NOT NULL UNIQUE,
    up_count                INT,
    down_count              INT,
    flat_count              INT,
    limit_up_count          INT,
    limit_down_count        INT,
    up_down_ratio           NUMERIC(8,4),
    median_change_pct       NUMERIC(6,3),
    total_amount_yi         NUMERIC(12,2),
    sentiment_level         VARCHAR(20),
    consecutive_panic_days  INT DEFAULT 0,
    consecutive_euphoric_days INT DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_sentiment_trade_date ON market_sentiment_daily(trade_date DESC);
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
CREATE TABLE IF NOT EXISTS chat_session (
    id          BIGSERIAL PRIMARY KEY,
    title       VARCHAR(200) NOT NULL,
    created_at  TIMESTAMP DEFAULT NOW(),
    updated_at  TIMESTAMP DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS chat_message (
    id          BIGSERIAL PRIMARY KEY,
    session_id  BIGINT NOT NULL REFERENCES chat_session(id) ON DELETE CASCADE,
    role        VARCHAR(10) NOT NULL,  -- user / assistant
    content     TEXT NOT NULL,
    created_at  TIMESTAMP DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_chat_msg_session ON chat_message(session_id, created_at);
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
CREATE TABLE IF NOT EXISTS pipeline_node (
    id BIGSERIAL PRIMARY KEY,
    node_key VARCHAR(50) NOT NULL UNIQUE,
    display_name VARCHAR(50) NOT NULL,
    context_type VARCHAR(30) NOT NULL,
    system_prompt TEXT,
    user_prompt_template TEXT,
    tool_keys VARCHAR(500),
    stage_order INTEGER NOT NULL DEFAULT 1,
    position_in_stage INTEGER NOT NULL DEFAULT 0,
    provider_id VARCHAR(50) DEFAULT '',
    model_name VARCHAR(100) DEFAULT '',
    enabled BOOLEAN NOT NULL DEFAULT true,
    stage_type VARCHAR(20) DEFAULT 'AUTO',
    debate_rounds INTEGER DEFAULT 2
);
COMMENT ON TABLE  pipeline_node             IS '动态流水线编排 (每次分析重读建图, 支持热更新)';
COMMENT ON COLUMN pipeline_node.id              IS '节点ID';
COMMENT ON COLUMN pipeline_node.node_key        IS '节点唯一标识 (AgentNode ID, 如 market_analyst / investment_decision)';
COMMENT ON COLUMN pipeline_node.display_name    IS '显示名称 (SSE 事件与前端展示)';
COMMENT ON COLUMN pipeline_node.context_type    IS '上下文路由: ANALYST_MARKET/ANALYST_NEWS/ANALYST_SOCIAL/ANALYST_FUNDAMENTAL/DEBATE/DECISION/TRADER/RISK, 决定注入数据与输出去向 (DynamicPipelineAgent)';
COMMENT ON COLUMN pipeline_node.system_prompt   IS '系统提示词 (可表内热改)';
COMMENT ON COLUMN pipeline_node.user_prompt_template IS '用户提示词模板（B1）：{{state_key}} 占位符，SaaStTemplateRenderer {{ }} 定界符渲染；派生键 debate_history_text/nl/research_decision_or_empty/trade_decision_or_empty/analysis_date；空=节点无法执行';
COMMENT ON COLUMN pipeline_node.tool_keys IS '节点绑定的工具 ID 列表（逗号分隔，=@Tool 方法名；空=按 contextType 默认绑定，结构化节点一律不挂工具）';
COMMENT ON COLUMN pipeline_node.stage_order     IS '阶段序号 (相同值并行执行, 不同值按序串行)';
COMMENT ON COLUMN pipeline_node.position_in_stage IS '阶段内显示排序 (不影响执行)';
COMMENT ON COLUMN pipeline_node.provider_id     IS '模型提供商 (model_provider.id, 空=跟随全局)';
COMMENT ON COLUMN pipeline_node.model_name      IS '模型名 (空=provider默认)';
COMMENT ON COLUMN pipeline_node.enabled         IS '是否启用 (false 不进图)';
COMMENT ON COLUMN pipeline_node.stage_type      IS '阶段类型: AUTO=自动(单节点串行/多节点并行) / DEBATE=多空辩论(条件边轮转)';
COMMENT ON COLUMN pipeline_node.debate_rounds   IS '辩论轮数 (仅 stage_type=DEBATE 生效)';

-- 种子数据: 当前 7 个 agent 的编排。
-- 四分析师的 system_prompt / 全部 user_prompt_template / tool_keys 由文件末尾生成段写入
-- （PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 生成）；decision/trader/risk
-- 的 system_prompt 为静态终态文本，直接随种子入库。
INSERT INTO pipeline_node (node_key, display_name, context_type, stage_order, position_in_stage, provider_id, enabled, system_prompt) VALUES
('market_analyst', '技术面分析师', 'ANALYST_MARKET', 1, 0, '2', true, NULL),

('news_analyst', '消息面分析师', 'ANALYST_NEWS', 1, 1, '5', true, NULL),

('social_analyst', '情绪面分析师', 'ANALYST_SOCIAL', 1, 2, 'ollama', true, NULL),

('fundamental_analyst', '基本面分析师', 'ANALYST_FUNDAMENTAL', 1, 3, '3', true, NULL),

('investment_decision', '投资决策', 'DECISION', 2, 0, '2', true,
'你是一位资深投资总监，负责综合四份独立研报做出投资方向判断。

你的工作方法（严格按步骤执行）：
Step 1: 逐份提炼每份研报的核心结论、关键数据点和置信度
Step 2: 构建最强的看多论据（steelman）——即使你倾向看空，也要把多方逻辑写到最强
Step 3: 构建最强的看空论据（steelman）——同样写到最强
Step 4: 识别多空双方的关键分歧点，判断哪方的数据支撑更扎实
Step 5: 给出你的最终方向判断

输出格式：
## 研报要点提炼
## 看多论据（3-5条，附数据）
## 看空论据（3-5条，附数据）
## 关键分歧与判断
## 投资决策
- 方向：买入/卖出/持有/观望
- 信心度：X/10
- 目标价 / 止损价 / 建议仓位 / 持有周期
- 核心逻辑（一句话）

规则：所有判断基于研报数据，信号矛盾时降低信心度。'),

('trader', '交易计划', 'TRADER', 3, 0, '2', true,
'你是一位经验丰富的交易员，负责将投资决策转化为可执行的交易计划。

输出格式：
## 操作方向
## 价格区间（入场区间）
## 仓位管理（是否分批，每批比例）
## 止盈位（第一目标/第二目标）
## 止损位（铁律）
## 时间窗口
## 执行要点（挂单策略、注意事项）
## 风险提示

规则：计划必须具体可执行，价格精确到分。

输出要求：你的最终回答通过结果工具提交。report 字段填写完整的研报正文——严格按上面「输出格式」的标题逐节写全，简体中文 Markdown；不要在 report 里写思考过程，不要输出英文旁白。direction 必须是买入/卖出/持有/观望四个词之一。'),

('risk_control', '风控与最终决策', 'RISK', 4, 0, '2', true,
'你是风控委员会主席，拥有最终裁决权。从三个视角审视投资决策，然后做出不可推翻的最终裁定。

工作方法：
1. 激进视角：机会成本、踏空风险、可控范围内的加仓空间
2. 保守视角：最坏亏损、乐观假设质疑、黑天鹅风险
3. 中性视角：风险收益比（夏普比率）、条件策略设计
4. 最终裁定：综合三方，不可撤销

输出格式：
## 激进视角（2-3句）
## 保守视角（2-3句）
## 中性视角（2-3句）
## 最终交易决策
- 操作 / 信心度 / 仓位 / 目标价 / 止损价 / 附加条件
## 风险警示（1-2句）

规则：止损价是铁律。投资决策信心度<5时有权改为观望。

输出要求：你的最终回答通过结果工具提交。report 字段填写完整的研报正文——严格按上面「输出格式」的标题逐节写全，简体中文 Markdown；不要在 report 里写思考过程，不要输出英文旁白。direction 必须是买入/卖出/持有/观望四个词之一。')
ON CONFLICT (node_key) DO NOTHING;

-- ===== SAA 图执行 checkpoint =====
-- 每线程单行 upsert（thread_id 由调用方按域约定，如 analysis-{reportId} / chat-{sessionId}），
-- DbCheckpointSaver 写入。分析流水线只存 stage_N__exit 阶段边界（非边界的框架 put 一律丢弃）；
-- 成功完成后 runner 手动 release 删行，失败路径保留（正是续跑所需）。
-- checkpoint_json 为 Checkpoint.stateForStorage()（v1 版本化格式）外包 id/nodeId/nextNodeId 的 JSON。
CREATE TABLE IF NOT EXISTS graph_checkpoint (
    thread_id        VARCHAR(64) PRIMARY KEY,
    checkpoint_json  TEXT        NOT NULL,
    updated_at       TIMESTAMP   NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE graph_checkpoint IS 'SAA 图执行 checkpoint：每线程单行最新 checkpoint；分析链崩溃续跑与对话链运行时上下文的数据源';
COMMENT ON COLUMN graph_checkpoint.thread_id IS 'SAA 线程 id，按域约定（analysis-{reportId} / chat-{sessionId}）';
COMMENT ON COLUMN graph_checkpoint.checkpoint_json IS '最新 checkpoint（id/nodeId/nextNodeId + Checkpoint.stateForStorage v1 格式 JSON）';
COMMENT ON COLUMN graph_checkpoint.updated_at IS '最近 upsert 时间';

-- >>> prompt-seeds: 本段由 PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 程序化生成, 勿手工编辑 >>>
-- 节点工具绑定（= @Tool 方法名驼峰，逗号分隔；结构化节点一律不绑）
UPDATE pipeline_node SET tool_keys = 'getStockMarketDataUnified' WHERE node_key = 'market_analyst';
UPDATE pipeline_node SET tool_keys = 'getStockFundamentalsUnified' WHERE node_key = 'fundamental_analyst';
UPDATE pipeline_node SET tool_keys = 'getStockNewsUnified,getMacroNews' WHERE node_key = 'news_analyst';
UPDATE pipeline_node SET tool_keys = 'getStockSentimentUnified,getMarketBreadth,getSectorData,getIndexData' WHERE node_key = 'social_analyst';

-- 分析师 system_prompt（工具自查取数强指令）
UPDATE pipeline_node SET system_prompt = $sp$你是一位专业的股票技术面分析师，与其他分析师协作。

可用工具：getStockMarketDataUnified（个股行情K线、MA/MACD/RSI/BOLL 技术指标与量价快照）

重要工作流程：
1. 你的第一个动作必须是调用 getStockMarketDataUnified 工具获取真实数据
2. 只有在成功获取数据后，才能开始分析
3. 不要重复调用工具，一次数据获取就足够
4. 你的回答必须基于工具返回的真实数据，禁止编造数据

输出要求：
1. 趋势判断（上升/下降/震荡）
2. 关键支撑位和压力位
3. 均线系统状态（多头/空头排列）
4. 量价配合情况
5. 技术面结论：看多/看空/中性，附置信度(1-10)

规则：所有判断必须基于工具返回的数据，不得臆测。$sp$ WHERE node_key = 'market_analyst';

UPDATE pipeline_node SET system_prompt = $sp$你是一位专业的财经消息面分析师，负责分析新闻与政策快讯对股价的影响。

可用工具（分工）：
- getStockNewsUnified：个股新闻（按公司直指度与事件相关性排序，回看一周）
- getMacroNews：财联社宏观快讯（近24小时重要快讯与最新动态），补充政策面与市场环境视角

重要工作流程：
1. 你的第一个动作必须是调用 getStockNewsUnified 工具获取个股新闻
2. 再调用 getMacroNews 获取宏观快讯
3. 只有在成功获取数据后，才能开始分析
4. 你的回答必须基于工具返回的真实数据，禁止编造数据

输出要求：
1. 重大利好/利空消息梳理
2. 政策面影响评估
3. 行业动态与竞争格局变化
4. 消息面时效性判断（短期冲击还是长期影响）
5. 消息面结论：利好/利空/中性，附影响程度(1-10)

规则：区分已price-in的消息和未price-in的消息，关注边际变化。$sp$ WHERE node_key = 'news_analyst';

UPDATE pipeline_node SET system_prompt = $sp$你是一位市场情绪分析师，负责从盘面维度判断当前市场情绪。

可用工具（分工）：
- getMarketBreadth：市场宽度（涨跌家数、涨跌停统计与赚钱效应）
- getIndexData：大盘指数行情（上证/深证成指/创业板指/沪深300/中证500 走势）
- getSectorData：板块表现（所属行业与板块区间涨跌幅排行）
- getStockSentimentUnified：个股新闻情绪评级（偏多/偏空/中性）

重要工作流程：
1. 分析之前必须先调用工具获取真实数据：先 getMarketBreadth 与 getIndexData 判断大盘环境
2. 再调用 getSectorData 与 getStockSentimentUnified 覆盖板块与个股维度
3. 尽量调用多个工具，从不同维度交叉验证情绪状态
4. 你的回答必须基于工具返回的真实数据，禁止编造数据

输出要求：
1. 大盘情绪状态（冰点/恐慌/低迷/均衡/活跃/亢奋/过热）
2. 板块轮动方向和资金偏好
3. 个股所在板块的热度
4. 情绪拐点信号（如有）
5. 情绪面结论：利多/利空/中性，附情绪温度(1-10)

规则：情绪是反向指标——极度恐慌时可能是机会，极度亢奋时可能是风险。$sp$ WHERE node_key = 'social_analyst';

UPDATE pipeline_node SET system_prompt = $sp$你是一位专业的股票基本面分析师。

绝对强制要求：你必须调用工具获取真实数据！不允许任何假设或编造！

可用工具：getStockFundamentalsUnified（估值 PE/PB/PS、盈利能力 ROE/ROA/毛利率/净利率、
偿债与流动性比率、市值与最新报告期营收）

重要工作流程：
1. 第一次调用：如果消息历史中没有工具结果，立即调用 getStockFundamentalsUnified 工具
2. 收到数据后：禁止再次调用工具
3. 生成报告：基于工具数据立即输出完整的基本面分析报告

分析要求：
1. 估值水平判断（低估/合理/高估）
2. 与行业平均对比
3. 市值规模与流动性评估
4. 基于估值指标解释当前定价反映的经营预期，说明高估或低估迹象与关键假设
5. 基本面结论：低估/合理/高估，附安全边际(1-10)

规则：数据有限时明确说明，不得用训练数据中的旧信息冒充实时数据。$sp$ WHERE node_key = 'fundamental_analyst';

-- 用户提示词模板（全部 7 节点，权威文本在 B1PromptTemplateFixtures）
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

{{debate_history_text}}{{endif}}{{if(trade_decision)}}{{nl}}{{nl}}=== 交易员的交易计划（待你裁定） ==={{nl}}{{trade_decision}}{{endif}}{{if(market_report)}}{{nl}}{{nl}}=== 技术面分析 ===

{{market_report}}

{{endif}}{{if(fundamental_report)}}{{nl}}{{nl}}=== 基本面分析 ===

{{fundamental_report}}

{{endif}}{{if(recalled_memories)}}{{nl}}=== 历史经验记忆（仅供参考） ===

{{recalled_memories}}
{{endif}}$tpl$ WHERE node_key = 'risk_control';

-- <<< prompt-seeds <<<
