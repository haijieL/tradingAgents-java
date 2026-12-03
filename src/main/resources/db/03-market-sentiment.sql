-- 市场情绪数据表 - 每日涨跌家数统计缓存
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
