-- SAA 图执行 checkpoint 持久化：每线程单行 upsert（thread_id 由调用方按域约定，如
-- analysis-{reportId} / chat-{sessionId}），DbCheckpointSaver 写入。分析流水线只存
-- stage_N__exit 阶段边界（非边界的框架 put 一律丢弃）；成功完成后 runner 手动 release 删行，
-- 失败路径保留（正是续跑所需）。checkpoint_json 为 Checkpoint.stateForStorage()（v1 版本化格式）
-- 外包 id/nodeId/nextNodeId 的 JSON。

CREATE TABLE IF NOT EXISTS graph_checkpoint (
    thread_id        VARCHAR(64) PRIMARY KEY,
    checkpoint_json  TEXT        NOT NULL,
    updated_at       TIMESTAMP   NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE graph_checkpoint IS 'SAA 图执行 checkpoint：每线程单行最新 checkpoint；分析链崩溃续跑与对话链运行时上下文的数据源';
COMMENT ON COLUMN graph_checkpoint.thread_id IS 'SAA 线程 id，按域约定（analysis-{reportId} / chat-{sessionId}）';
COMMENT ON COLUMN graph_checkpoint.checkpoint_json IS '最新 checkpoint（id/nodeId/nextNodeId + Checkpoint.stateForStorage v1 格式 JSON）';
COMMENT ON COLUMN graph_checkpoint.updated_at IS '最近 upsert 时间';

ALTER TABLE analysis_report ADD COLUMN IF NOT EXISTS graph_fingerprint VARCHAR(64);
COMMENT ON COLUMN analysis_report.graph_fingerprint IS '建图拓扑指纹（GraphFingerprint：SHA-256 hex64 over StageSpec 列表）；resume 前与当前建图重算值比对，不一致拒绝续跑（native 轨护栏）';
