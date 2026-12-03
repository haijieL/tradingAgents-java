package com.tradingagents.data.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 每日市场情绪 (表: market_sentiment_daily)
 */
@Data
@Entity
@Table(name = "market_sentiment_daily")
public class MarketSentimentDaily {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 交易日期 (唯一) */
    private LocalDate tradeDate;

    /** 上涨家数 */
    private Integer upCount;

    /** 下跌家数 */
    private Integer downCount;

    /** 平盘家数 */
    private Integer flatCount;

    /** 涨停家数 */
    private Integer limitUpCount;

    /** 跌停家数 */
    private Integer limitDownCount;

    /** 涨跌比 (up/down) */
    private BigDecimal upDownRatio;

    /** 全市场中位涨跌幅 (%) */
    private BigDecimal medianChangePct;

    /** 两市总成交额 (亿元) */
    private BigDecimal totalAmountYi;

    /** 情绪分级: PANIC / COLD / NEUTRAL / WARM / EUPHORIC */
    private String sentimentLevel;

    /** 连续恐慌天数 */
    private Integer consecutivePanicDays;

    /** 连续亢奋天数 */
    private Integer consecutiveEuphoricDays;
}
