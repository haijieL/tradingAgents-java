-- 08-kline-numeric-widen.sql
-- K线指标列扩宽: NUMERIC(6,3) → NUMERIC(12,3) (change_pct / amplitude / turnover, 三张表)
-- 背景: 前复权(fqt=1)历史数据中复权价穿越零轴附近(高分红股票如600519约2001-2010年),
--       东财算出的涨跌幅/振幅远超999.999, 撞NUMERIC(6,3)上限报"numeric 字段溢出",
--       导致syncAllTimeframes整个事务回滚、K线零入库 (2026-12-01实测)
-- 幂等脚本: 同类型ALTER可重复执行; 对应01-init.sql已同步修改(新库)

ALTER TABLE kline_daily   ALTER COLUMN change_pct TYPE NUMERIC(12,3);
ALTER TABLE kline_daily   ALTER COLUMN amplitude  TYPE NUMERIC(12,3);
ALTER TABLE kline_daily   ALTER COLUMN turnover   TYPE NUMERIC(12,3);
ALTER TABLE kline_weekly  ALTER COLUMN change_pct TYPE NUMERIC(12,3);
ALTER TABLE kline_weekly  ALTER COLUMN amplitude  TYPE NUMERIC(12,3);
ALTER TABLE kline_weekly  ALTER COLUMN turnover   TYPE NUMERIC(12,3);
ALTER TABLE kline_monthly ALTER COLUMN change_pct TYPE NUMERIC(12,3);
ALTER TABLE kline_monthly ALTER COLUMN amplitude  TYPE NUMERIC(12,3);
ALTER TABLE kline_monthly ALTER COLUMN turnover   TYPE NUMERIC(12,3);
