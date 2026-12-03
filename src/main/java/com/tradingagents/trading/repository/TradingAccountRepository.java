package com.tradingagents.trading.repository;

import com.tradingagents.trading.entity.TradingAccount;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TradingAccountRepository extends JpaRepository<TradingAccount, Long> {
}
