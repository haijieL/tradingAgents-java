-- 05-simplify-agents.sql
-- 精简 Agent 流水线：12 → 7 个 Agent
-- 新增 investment_decision 和 risk_control，旧 agent 配置保留但不再被 Graph 引用

INSERT INTO agent_config (agent_id, display_name, provider_id, model_name, execution_order, is_deep)
VALUES ('investment_decision', '投资决策', '', '', 5, true)
ON CONFLICT (agent_id) DO NOTHING;

INSERT INTO agent_config (agent_id, display_name, provider_id, model_name, execution_order, is_deep)
VALUES ('risk_control', '风控决策', '', '', 7, true)
ON CONFLICT (agent_id) DO NOTHING;

-- 更新活跃 agent 的排序
UPDATE agent_config SET execution_order = 1 WHERE agent_id = 'market_analyst';
UPDATE agent_config SET execution_order = 2 WHERE agent_id = 'news_analyst';
UPDATE agent_config SET execution_order = 3 WHERE agent_id = 'social_analyst';
UPDATE agent_config SET execution_order = 4 WHERE agent_id = 'fundamental_analyst';
UPDATE agent_config SET execution_order = 5 WHERE agent_id = 'investment_decision';
UPDATE agent_config SET execution_order = 6 WHERE agent_id = 'trader';
UPDATE agent_config SET execution_order = 7 WHERE agent_id = 'risk_control';
UPDATE agent_config SET execution_order = 8 WHERE agent_id = 'advisor';
