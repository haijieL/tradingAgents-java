-- Chat sessions for advisor conversation
CREATE TABLE IF NOT EXISTS chat_session (
    id          BIGSERIAL PRIMARY KEY,
    title       VARCHAR(200) NOT NULL,
    created_at  TIMESTAMP DEFAULT NOW(),
    updated_at  TIMESTAMP DEFAULT NOW()
);

-- Chat messages
CREATE TABLE IF NOT EXISTS chat_message (
    id          BIGSERIAL PRIMARY KEY,
    session_id  BIGINT NOT NULL REFERENCES chat_session(id) ON DELETE CASCADE,
    role        VARCHAR(10) NOT NULL,  -- user / assistant
    content     TEXT NOT NULL,
    created_at  TIMESTAMP DEFAULT NOW()
);
CREATE INDEX idx_chat_msg_session ON chat_message(session_id, created_at);

-- Add advisor agent config
INSERT INTO agent_config (agent_id, display_name, execution_order, is_deep)
VALUES ('advisor', '投研顾问', 13, true)
ON CONFLICT (agent_id) DO NOTHING;
