package com.tradingagents.data.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 股票基础信息 (表: stock_info)
 */
@Data
@Entity
@Table(name = "stock_info")
public class StockInfo {

    /** 股票代码，如 600519 */
    @Id
    private String code;

    /** 股票名称 */
    private String name;

    /** 市场: SH / SZ */
    private String market;

    /** 所属行业 */
    private String industry;

    /** 上市日期 */
    private LocalDate listDate;

    @CreationTimestamp
    private LocalDateTime createdAt;
}
