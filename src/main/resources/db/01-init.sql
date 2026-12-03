-- TradingAgents Java - Database Schema
-- TimescaleDB (PG16) + PgVector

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
    -- RAG经验记忆
    recalled_memories TEXT
);
CREATE INDEX idx_report_stock ON analysis_report(stock_code, created_at DESC);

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
CREATE INDEX idx_memory_agent ON agent_memory(agent_type);
CREATE INDEX idx_memory_embedding ON agent_memory USING hnsw (embedding vector_cosine_ops);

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

-- 插入默认Agent配置 (12个agent)
INSERT INTO agent_config (agent_id, display_name, execution_order, is_deep) VALUES
    ('market_analyst', '技术面分析师', 1, false),
    ('news_analyst', '消息面分析师', 2, false),
    ('social_analyst', '舆情分析师', 3, false),
    ('fundamental_analyst', '基本面分析师', 4, false),
    ('bull_researcher', '多头研究员', 5, false),
    ('bear_researcher', '空头研究员', 6, false),
    ('research_manager', '研究主管', 7, true),
    ('trader', '交易员', 8, true),
    ('risk_aggressive', '激进风控', 9, false),
    ('risk_conservative', '保守风控', 10, false),
    ('risk_neutral', '中性风控', 11, false),
    ('risk_manager', '风控主席', 12, true)
ON CONFLICT (agent_id) DO NOTHING;

-- 插入全局默认配置 (agent_id = '__global__')
INSERT INTO agent_config (agent_id, display_name, provider_id, model_name)
VALUES ('__global__', '全局默认', 'ollama', '')
ON CONFLICT (agent_id) DO NOTHING;
