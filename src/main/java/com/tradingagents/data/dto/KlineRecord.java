package com.tradingagents.data.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 通用K线数据载体 (provider 层 DTO)
 * 调用点: TencentDataProvider.fetchKlineDataBySecid 返回元素
 *   r.close() / r.high() / r.low() 均为 BigDecimal
 */
public record KlineRecord(
        LocalDate tradeDate,
        BigDecimal open,
        BigDecimal high,
        BigDecimal low,
        BigDecimal close,
        Long volume,
        BigDecimal amount,
        BigDecimal changePct,
        BigDecimal amplitude,
        BigDecimal changeAmt,
        BigDecimal turnover
) {
}
