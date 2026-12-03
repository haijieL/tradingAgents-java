package com.tradingagents.trading.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "trade_order")
public class TradeOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "stock_code", length = 10, nullable = false)
    private String stockCode;

    @Column(length = 4, nullable = false)
    private String direction;

    @Column(precision = 10, scale = 3, nullable = false)
    private BigDecimal price;

    @Column(nullable = false)
    private Integer quantity;

    @Column(precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(length = 10)
    private String status;

    @Column(name = "analysis_id")
    private Long analysisId;

    @Column(length = 200)
    private String remark;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (status == null) status = "FILLED";
        if (amount == null) amount = price.multiply(BigDecimal.valueOf(quantity));
    }
}
