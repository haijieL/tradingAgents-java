-- 07-pipeline-node-debate.sql
-- 补充 pipeline_node 的辩论模式列（stage_type / debate_rounds）
-- 幂等脚本：已有列时自动跳过，可重复执行，适用于已初始化的库

ALTER TABLE pipeline_node
    ADD COLUMN IF NOT EXISTS stage_type VARCHAR(20) DEFAULT 'AUTO',
    ADD COLUMN IF NOT EXISTS debate_rounds INTEGER DEFAULT 2;
