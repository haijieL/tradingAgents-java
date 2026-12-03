package com.tradingagents.trading.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record TradeRequest(
        @NotNull Long accountId,
        @NotBlank @Pattern(regexp = "^\\d{6}$") String stockCode,
        @NotBlank @Pattern(regexp = "BUY|SELL") String direction,
        @NotNull @Positive BigDecimal price,
        @NotNull @Positive @Min(100) Integer quantity,
        Long analysisId,
        String remark
) {}
