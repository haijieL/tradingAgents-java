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
