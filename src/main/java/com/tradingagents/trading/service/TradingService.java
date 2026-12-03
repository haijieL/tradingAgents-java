package com.tradingagents.trading.service;

import com.tradingagents.data.entity.KlineDaily;
import com.tradingagents.data.repository.KlineDailyRepository;
import com.tradingagents.trading.dto.AccountSummary;
import com.tradingagents.trading.dto.PositionVO;
import com.tradingagents.trading.dto.TradeRequest;
import com.tradingagents.trading.entity.TradeOrder;
import com.tradingagents.trading.entity.TradePosition;
import com.tradingagents.trading.entity.TradingAccount;
import com.tradingagents.trading.repository.TradeOrderRepository;
import com.tradingagents.trading.repository.TradePositionRepository;
import com.tradingagents.trading.repository.TradingAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 模拟交易服务
 * 支持买入/卖出、持仓管理、盈亏计算
 */
@Service
public class TradingService {

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);
    private static final BigDecimal COMMISSION_RATE = new BigDecimal("0.00025"); // 万2.5佣金
    private static final BigDecimal MIN_COMMISSION = new BigDecimal("5.00");     // 最低5元
    private static final BigDecimal STAMP_TAX_RATE = new BigDecimal("0.0005");   // 卖出印花税万5

    private final TradingAccountRepository accountRepo;
    private final TradeOrderRepository orderRepo;
    private final TradePositionRepository positionRepo;
    private final KlineDailyRepository klineRepo;

    public TradingService(TradingAccountRepository accountRepo,
                          TradeOrderRepository orderRepo,
                          TradePositionRepository positionRepo,
                          KlineDailyRepository klineRepo) {
        this.accountRepo = accountRepo;
        this.orderRepo = orderRepo;
        this.positionRepo = positionRepo;
        this.klineRepo = klineRepo;
    }

    /**
     * 执行买入
     */
    @Transactional
    public TradeOrder buy(TradeRequest req) {
        TradingAccount account = getAccount(req.accountId());
        BigDecimal amount = req.price().multiply(BigDecimal.valueOf(req.quantity()));
        BigDecimal commission = calcCommission(amount);
        BigDecimal totalCost = amount.add(commission);

        // 资金检查
        if (account.getAvailable().compareTo(totalCost) < 0) {
            throw new InsufficientFundsException(
                    "可用资金不足: 需要 " + totalCost + ", 可用 " + account.getAvailable());
        }

        // 扣款
        account.setBalance(account.getBalance().subtract(totalCost));
        accountRepo.save(account);

        // 更新持仓
        TradePosition position = positionRepo
                .findByAccountIdAndStockCode(req.accountId(), req.stockCode())
                .orElseGet(() -> {
                    TradePosition p = new TradePosition();
                    p.setAccountId(req.accountId());
                    p.setStockCode(req.stockCode());
                    p.setQuantity(0);
                    p.setAvgCost(BigDecimal.ZERO);
                    return p;
                });

        // 计算新均价: (原持仓*原均价 + 新买入*新价) / 总数量
        BigDecimal oldTotal = position.getAvgCost().multiply(BigDecimal.valueOf(position.getQuantity()));
        BigDecimal newTotal = oldTotal.add(amount);
        int newQty = position.getQuantity() + req.quantity();
        position.setAvgCost(newTotal.divide(BigDecimal.valueOf(newQty), 3, RoundingMode.HALF_UP));
        position.setQuantity(newQty);
        positionRepo.save(position);

        // 记录订单
        TradeOrder order = createOrder(req, amount, "买入");
        log.info("BUY {} x {} @ {} = {}, commission={}", req.stockCode(), req.quantity(), req.price(), amount, commission);
        return order;
    }

    /**
     * 执行卖出
     */
    @Transactional
    public TradeOrder sell(TradeRequest req) {
        TradingAccount account = getAccount(req.accountId());
        TradePosition position = positionRepo
                .findByAccountIdAndStockCode(req.accountId(), req.stockCode())
                .orElseThrow(() -> new IllegalArgumentException("无持仓: " + req.stockCode()));

        // 持仓检查
        if (position.getQuantity() < req.quantity()) {
            throw new IllegalArgumentException(
                    "持仓不足: 持有 " + position.getQuantity() + ", 卖出 " + req.quantity());
        }

        BigDecimal amount = req.price().multiply(BigDecimal.valueOf(req.quantity()));
        BigDecimal commission = calcCommission(amount);
        BigDecimal stampTax = amount.multiply(STAMP_TAX_RATE);
        BigDecimal netIncome = amount.subtract(commission).subtract(stampTax);

        // 入账
        account.setBalance(account.getBalance().add(netIncome));
        accountRepo.save(account);

        // 更新持仓
        int newQty = position.getQuantity() - req.quantity();
        if (newQty == 0) {
            positionRepo.delete(position);
        } else {
            position.setQuantity(newQty);
            positionRepo.save(position);
        }

        // 计算已实现盈亏
        BigDecimal cost = position.getAvgCost().multiply(BigDecimal.valueOf(req.quantity()));
        BigDecimal realizedPnl = amount.subtract(cost).subtract(commission).subtract(stampTax);

        TradeOrder order = createOrder(req, amount, "卖出, 盈亏: " + realizedPnl.setScale(2, RoundingMode.HALF_UP));
        log.info("SELL {} x {} @ {} = {}, realizedPnl={}", req.stockCode(), req.quantity(), req.price(), amount, realizedPnl);
        return order;
    }

    /**
     * 获取账户总览 (含持仓实时盈亏)
     */
    public AccountSummary getAccountSummary(Long accountId) {
        TradingAccount account = getAccount(accountId);
        List<TradePosition> positions = positionRepo.findByAccountId(accountId);

        BigDecimal totalMarketValue = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        List<PositionVO> positionVOs = new java.util.ArrayList<>();

        for (TradePosition pos : positions) {
            BigDecimal currentPrice = getLatestPrice(pos.getStockCode());
            totalMarketValue = totalMarketValue.add(pos.marketValue(currentPrice));
            totalCost = totalCost.add(pos.getAvgCost().multiply(BigDecimal.valueOf(pos.getQuantity())));
            positionVOs.add(PositionVO.from(pos, currentPrice));
        }

        BigDecimal totalAssets = account.getBalance().add(totalMarketValue);
        BigDecimal totalPnl = totalMarketValue.subtract(totalCost);
        BigDecimal totalPnlRatio = totalCost.compareTo(BigDecimal.ZERO) > 0
                ? totalPnl.divide(totalCost, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100))
                : BigDecimal.ZERO;

        return new AccountSummary(
                account.getId(),
                account.getName(),
                account.getBalance(),
                account.getFrozen(),
                account.getAvailable(),
                totalMarketValue,
                totalAssets,
                totalPnl,
                totalPnlRatio,
                positionVOs
        );
    }

    /**
     * 获取交易记录
     */
    public List<TradeOrder> getOrderHistory(Long accountId) {
        return orderRepo.findByAccountIdOrderByCreatedAtDesc(accountId);
    }

    /**
     * 获取最新价格 (从K线数据取最近收盘价)
     */
    public BigDecimal getLatestPrice(String stockCode) {
        List<KlineDaily> klines = klineRepo.findRecentByCode(stockCode, 1);
        if (klines.isEmpty()) return BigDecimal.ZERO;
        return klines.get(0).getClose();
    }

    private TradingAccount getAccount(Long accountId) {
        return accountRepo.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("账户不存在: " + accountId));
    }

    private TradeOrder createOrder(TradeRequest req, BigDecimal amount, String remark) {
        TradeOrder order = new TradeOrder();
        order.setAccountId(req.accountId());
        order.setStockCode(req.stockCode());
        order.setDirection(req.direction());
        order.setPrice(req.price());
        order.setQuantity(req.quantity());
        order.setAmount(amount);
        order.setAnalysisId(req.analysisId());
        order.setRemark(remark);
        return orderRepo.save(order);
    }

    private BigDecimal calcCommission(BigDecimal amount) {
        BigDecimal commission = amount.multiply(COMMISSION_RATE);
        return commission.compareTo(MIN_COMMISSION) < 0 ? MIN_COMMISSION : commission;
    }

    public static class InsufficientFundsException extends RuntimeException {
        public InsufficientFundsException(String message) { super(message); }
    }
}
