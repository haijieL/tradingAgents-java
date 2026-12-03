-- 09-kline-column-comments.sql
-- K线三表(kline_daily/weekly/monthly)补字段注解: COMMENT ON TABLE/COLUMN
-- 背景: 2026-12-01 实体字段已补齐显式@Column与javadoc, DDL侧同步补齐等价注解,
--       便于psql/pgAdmin/IDEA数据源中直查字段含义
-- 幂等脚本: COMMENT ON重复执行只是覆盖注释, 无副作用; 对应01-init.sql已同步修改(新库)
-- 注意: 本文件为UTF-8编码, Windows GBK控制台用psql -f执行前须让客户端按UTF-8读取
--       (脚本内已SET client_encoding, 必要时环境变量PGCLIENTENCODING=UTF8)

SET client_encoding = 'UTF8';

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
