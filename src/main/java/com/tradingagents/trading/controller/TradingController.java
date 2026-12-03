package com.tradingagents.trading.controller;

import com.tradingagents.api.entity.AnalysisReport;
import com.tradingagents.api.repository.AnalysisReportRepository;
import com.tradingagents.trading.dto.AccountSummary;
import com.tradingagents.trading.dto.TradeRequest;
import com.tradingagents.trading.entity.TradeOrder;
import com.tradingagents.trading.service.TradingService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模拟交易API
 */
@RestController
@RequestMapping("/api/trading")
@CrossOrigin(origins = "*")
public class TradingController {

    private final TradingService tradingService;
    private final AnalysisReportRepository reportRepository;

    public TradingController(TradingService tradingService,
                             AnalysisReportRepository reportRepository) {
        this.tradingService = tradingService;
        this.reportRepository = reportRepository;
    }

    /** 账户总览 (含持仓盈亏) */
    @GetMapping("/account/{accountId}")
    public AccountSummary getAccount(@PathVariable Long accountId) {
        return tradingService.getAccountSummary(accountId);
    }

    /** 买入 */
    @PostMapping("/buy")
    public ResponseEntity<?> buy(@Valid @RequestBody TradeRequest request) {
        try {
            TradeRequest req = new TradeRequest(
                    request.accountId(), request.stockCode(), "BUY",
                    request.price(), request.quantity(), request.analysisId(), request.remark()
            );
            TradeOrder order = tradingService.buy(req);
            return ResponseEntity.ok(order);
        } catch (TradingService.InsufficientFundsException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 卖出 */
    @PostMapping("/sell")
    public ResponseEntity<?> sell(@Valid @RequestBody TradeRequest request) {
        try {
            TradeRequest req = new TradeRequest(
                    request.accountId(), request.stockCode(), "SELL",
                    request.price(), request.quantity(), request.analysisId(), request.remark()
            );
            TradeOrder order = tradingService.sell(req);
            return ResponseEntity.ok(order);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 交易记录 */
    @GetMapping("/orders/{accountId}")
    public List<TradeOrder> getOrders(@PathVariable Long accountId) {
        return tradingService.getOrderHistory(accountId);
    }

    /** 获取股票最新价格 */
    @GetMapping("/price/{stockCode}")
    public Map<String, Object> getPrice(@PathVariable String stockCode) {
        return Map.of("stockCode", stockCode, "price", tradingService.getLatestPrice(stockCode));
    }

    /**
     * 按分析决策执行交易
     * 解析报告中的最终决策(买入/卖出)，自动计算仓位并下单
     */
    @PostMapping("/execute-decision/{reportId}")
    public ResponseEntity<?> executeDecision(
            @PathVariable Long reportId,
            @RequestParam(defaultValue = "1") Long accountId) {

        AnalysisReport report = reportRepository.findById(reportId).orElse(null);
        if (report == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "报告不存在: " + reportId));
        }

        String decision = report.getFinalDecision();
        if (decision == null || decision.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "该报告没有最终决策"));
        }

        // 解析决策方向
        String direction = parseDirection(decision);
        if (direction == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "无法解析决策方向，原文: " + decision.substring(0, Math.min(100, decision.length()))));
        }

        if ("HOLD".equals(direction) || "WAIT".equals(direction)) {
            return ResponseEntity.ok(Map.of(
                    "action", direction,
                    "message", "决策为持有/观望，无需交易",
                    "stockCode", report.getStockCode()
            ));
        }

        // 获取最新价格
        BigDecimal price = tradingService.getLatestPrice(report.getStockCode());
        if (price.compareTo(BigDecimal.ZERO) <= 0) {
            return ResponseEntity.badRequest().body(Map.of("error", "无法获取 " + report.getStockCode() + " 的最新价格"));
        }

        // 解析建议仓位 (X成 → 可用资金的 X/10)
        int positionRatio = parsePositionRatio(decision); // 默认3成
        AccountSummary account = tradingService.getAccountSummary(accountId);
        BigDecimal available = account.available();

        // 计算数量: 可用资金 * 仓位比例 / 价格, 取整到100股
        BigDecimal budget = available.multiply(BigDecimal.valueOf(positionRatio))
                .divide(BigDecimal.TEN, 2, RoundingMode.HALF_UP);
        int quantity = budget.divide(price, 0, RoundingMode.DOWN)
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN)
                .multiply(BigDecimal.valueOf(100))
                .intValue();

        if (quantity < 100) {
            return ResponseEntity.badRequest().body(Map.of("error",
                    "可用资金不足，无法买入至少100股 (需 " + price.multiply(BigDecimal.valueOf(100)) + " 元)"));
        }

        // 执行交易
        try {
            TradeRequest req = new TradeRequest(
                    accountId, report.getStockCode(), direction,
                    price, quantity, reportId,
                    "AI决策: " + direction + " (报告#" + reportId + ", " + positionRatio + "成仓位)"
            );

            TradeOrder order;
            if ("BUY".equals(direction)) {
                order = tradingService.buy(req);
            } else {
                order = tradingService.sell(req);
            }

            return ResponseEntity.ok(Map.of(
                    "action", direction,
                    "order", order,
                    "positionRatio", positionRatio,
                    "message", String.format("已按AI决策%s %s %d股 @ %.2f元",
                            "BUY".equals(direction) ? "买入" : "卖出",
                            report.getStockCode(), quantity, price)
            ));
        } catch (TradingService.InsufficientFundsException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /** 从决策文本中解析方向: BUY / SELL / HOLD / WAIT */
    private String parseDirection(String decision) {
        String lower = decision.toLowerCase();
        // 匹配 "最终操作: 买入" 或 "操作方向: 买入" 等
        if (lower.contains("买入") || lower.contains("buy")) return "BUY";
        if (lower.contains("卖出") || lower.contains("sell")) return "SELL";
        if (lower.contains("持有") || lower.contains("hold")) return "HOLD";
        if (lower.contains("观望") || lower.contains("wait")) return "WAIT";
        return null;
    }

    /** 从决策文本中解析仓位比例 (X成) */
    private int parsePositionRatio(String decision) {
        // 匹配 "建议仓位: 3成" 或 "仓位: 5成"
        Matcher m = Pattern.compile("(\\d+)\\s*成").matcher(decision);
        if (m.find()) {
            int ratio = Integer.parseInt(m.group(1));
            return Math.max(1, Math.min(10, ratio)); // 限制1-10成
        }
        return 3; // 默认3成
    }
}
