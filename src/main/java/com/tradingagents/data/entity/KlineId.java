package com.tradingagents.data.entity;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;

/**
 * K线复合主键 (code + tradeDate)
 * 供 KlineDaily / KlineWeekly / KlineMonthly 共用 (@IdClass)
 */
public class KlineId implements Serializable {

    private String code;
    private LocalDate tradeDate;

    public KlineId() {}

    public KlineId(String code, LocalDate tradeDate) {
        this.code = code;
        this.tradeDate = tradeDate;
    }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public LocalDate getTradeDate() { return tradeDate; }
    public void setTradeDate(LocalDate tradeDate) { this.tradeDate = tradeDate; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        KlineId klineId = (KlineId) o;
        return Objects.equals(code, klineId.code) && Objects.equals(tradeDate, klineId.tradeDate);
    }

    @Override
    public int hashCode() { return Objects.hash(code, tradeDate); }
}
