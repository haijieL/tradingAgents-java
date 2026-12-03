package com.tradingagents.trading.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "trade_position", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"account_id", "stock_code"})
})
public class TradePosition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "stock_code", length = 10, nullable = false)
    private String stockCode;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "avg_cost", precision = 10, scale = 3)
    private BigDecimal avgCost;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void onSave() { updatedAt = LocalDateTime.now(); }

    public BigDecimal marketValue(BigDecimal currentPrice) {
        return currentPrice.multiply(BigDecimal.valueOf(quantity));
    }

    public BigDecimal unrealizedPnl(BigDecimal currentPrice) {
        return currentPrice.subtract(avgCost).multiply(BigDecimal.valueOf(quantity));
    }

    public BigDecimal pnlRatio(BigDecimal currentPrice) {
        if (avgCost.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO;
        return currentPrice.subtract(avgCost)
                .divide(avgCost, 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100));
    }
}
