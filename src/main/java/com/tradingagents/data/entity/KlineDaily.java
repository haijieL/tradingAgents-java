package com.tradingagents.data.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 日K线 (表: kline_daily, TimescaleDB hypertable)
 */
@Data
@Entity
@Table(name = "kline_daily")
@IdClass(KlineId.class)
public class KlineDaily {

    /** 股票代码 */
    @Id
    @Column(name = "code", nullable = false, length = 10)
    private String code;

    /** 交易日期 */
    @Id
    @Column(name = "trade_date", nullable = false)
    private LocalDate tradeDate;

    /** 开盘价 (元) */
    @Column(name = "open", precision = 10, scale = 3)
    private BigDecimal open;

    /** 最高价 (元) */
    @Column(name = "high", precision = 10, scale = 3)
    private BigDecimal high;

    /** 最低价 (元) */
    @Column(name = "low", precision = 10, scale = 3)
    private BigDecimal low;

    /** 收盘价 (元) */
    @Column(name = "close", precision = 10, scale = 3)
    private BigDecimal close;

    /** 成交量 (手) */
    @Column(name = "volume")
    private Long volume;

    /** 成交额 (元) */
    @Column(name = "amount", precision = 18, scale = 3)
    private BigDecimal amount;

    /** 振幅 (%) */
    @Column(name = "amplitude", precision = 12, scale = 3)
    private BigDecimal amplitude;

    /** 涨跌幅 (%) */
    @Column(name = "change_pct", precision = 12, scale = 3)
    private BigDecimal changePct;

    /** 涨跌额 (元) */
    @Column(name = "change_amt", precision = 10, scale = 3)
    private BigDecimal changeAmt;

    /** 换手率 (%) */
    @Column(name = "turnover", precision = 12, scale = 3)
    private BigDecimal turnover;
}
