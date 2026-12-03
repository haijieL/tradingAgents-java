package com.tradingagents.scheduler;

import com.tradingagents.api.entity.AnalysisReport;
import com.tradingagents.api.repository.AnalysisReportRepository;
import com.tradingagents.data.service.MarketDataService;
import com.tradingagents.memory.AgentMemoryService;
import com.tradingagents.model.ModelClientResolver;
import com.tradingagents.trading.dto.PositionVO;
import com.tradingagents.trading.service.TradingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class PortfolioReflectionScheduler {

    private static final Logger log = LoggerFactory.getLogger(PortfolioReflectionScheduler.class);

    private final TradingService tradingService;
    private final AnalysisReportRepository reportRepository;
    private final MarketDataService marketDataService;
    private final AgentMemoryService memoryService;
    private final ModelClientResolver modelClientResolver;

    public PortfolioReflectionScheduler(TradingService tradingService,
                                        AnalysisReportRepository reportRepository,
                                        MarketDataService marketDataService,
                                        AgentMemoryService memoryService,
                                        ModelClientResolver modelClientResolver) {
        this.tradingService = tradingService;
        this.reportRepository = reportRepository;
        this.marketDataService = marketDataService;
        this.memoryService = memoryService;
        this.modelClientResolver = modelClientResolver;
    }

    /**
     * 每日16:30执行持仓评估和反思
     * cron: 秒 分 时 日 月 星期
     */
    @Scheduled(cron = "0 30 16 * * MON-FRI")
    public void dailyPortfolioReflection() {
        log.info("=== 每日持仓评估开始 ===");

        try {
            var summary = tradingService.getAccountSummary(1L);
            List<PositionVO> positions = summary.positions();

            if (positions == null || positions.isEmpty()) {
                log.info("无持仓，跳过评估");
                return;
            }

            log.info("评估 {} 个持仓股票", positions.size());

            for (PositionVO pos : positions) {
                try {
                    evaluatePosition(pos);
                } catch (Exception e) {
                    log.error("评估 {} 失败", pos.stockCode(), e);
                }
            }

            log.info("=== 每日持仓评估完成 ===");
        } catch (Exception e) {
            log.error("每日持仓评估异常", e);
        }
    }

    private void evaluatePosition(PositionVO pos) {
        String code = pos.stockCode();
        log.info("评估持仓: {}", code);

        // Find most recent analysis report for this stock
        List<AnalysisReport> reports = reportRepository.findByStockCodeOrderByCreatedAtDesc(code);
        AnalysisReport latestReport = reports.isEmpty() ? null : reports.get(0);

        if (latestReport == null || latestReport.getFinalDecision() == null) {
            log.info("股票 {} 无历史分析报告，跳过", code);
            return;
        }

        // Build current market context
        String klineContext = marketDataService.buildMultiTimeframeContext(code, 30);
        String indicators = marketDataService.buildIndicatorSummary(code, 30);

        // Build evaluation prompt
        String prompt = """
                请对以下投资决策进行事后评估。

                ## 持仓信息
                - 股票: %s
                - 持仓数量: %d 股
                - 买入均价: %.3f 元
                - 当前价格: %.3f 元
                - 盈亏: %.2f%%

                ## 原始决策（%s）
                %s

                ## 当前市场数据
                %s

                ## 技术指标
                %s

                请评估：
                1. 当初的决策是否正确？（正确/错误/部分正确）
                2. 当前市场走势是否推翻了原来的结论？
                3. 如果结论发生了变化，请详细说明原因
                4. 给出经验教训（如果有的话）
                5. 当前建议：继续持有 / 加仓 / 减仓 / 清仓

                请严格按以下JSON格式输出（不要输出其他内容）：
                {"correct":"正确/错误/部分正确","conclusion_changed":true/false,"reason":"原因说明","lesson":"经验教训","current_advice":"继续持有/加仓/减仓/清仓"}
                """.formatted(
                code,
                pos.quantity(),
                pos.avgCost().doubleValue(),
                pos.currentPrice().doubleValue(),
                pos.pnlRatio().doubleValue(),
                latestReport.getCreatedAt() != null ? latestReport.getCreatedAt().toString() : "未知",
                truncate(latestReport.getFinalDecision(), 500),
                klineContext != null ? truncate(klineContext, 1500) : "无数据",
                indicators != null ? truncate(indicators, 800) : "无数据"
        );

        // Call LLM for evaluation (use risk_manager's model config for deep analysis)
        ChatClient client = modelClientResolver.resolve("risk_manager");
        String response = client.prompt()
                .system("你是一位严格的投资复盘分析师，客观评估过去的投资决策。只输出JSON，不要其他内容。")
                .user(prompt)
                .call()
                .content();

        log.info("LLM评估结果: {}", response);

        // Parse response and store reflection if needed
        if (response != null && !response.isBlank()) {
            // Extract JSON from response (handle markdown code blocks)
            String json = extractJson(response);

            // Simple keyword-based check for conclusion change
            boolean conclusionChanged = json.contains("\"conclusion_changed\":true")
                    || json.contains("\"conclusion_changed\": true");

            // Always store the reflection
            String decision = truncate(latestReport.getFinalDecision(), 300);
            String outcome = json;  // Store the full evaluation as outcome
            String lesson = extractField(json, "lesson");

            if (conclusionChanged || (lesson != null && !lesson.isBlank())) {
                memoryService.reflect(code, decision, outcome, lesson);
                log.info("反思已存储: {} - conclusion_changed={}", code, conclusionChanged);
            } else {
                log.info("股票 {} 评估完成，无需反思记录", code);
            }
        }
    }

    private String extractJson(String text) {
        // Remove markdown code block if present
        if (text.contains("```json")) {
            text = text.substring(text.indexOf("```json") + 7);
            text = text.substring(0, text.indexOf("```"));
        } else if (text.contains("```")) {
            text = text.substring(text.indexOf("```") + 3);
            text = text.substring(0, text.indexOf("```"));
        }
        return text.trim();
    }

    private String extractField(String json, String field) {
        try {
            String key = "\"" + field + "\"";
            int idx = json.indexOf(key);
            if (idx < 0) return "";
            int colonIdx = json.indexOf(":", idx + key.length());
            if (colonIdx < 0) return "";
            int startQuote = json.indexOf("\"", colonIdx + 1);
            if (startQuote < 0) return "";
            int endQuote = json.indexOf("\"", startQuote + 1);
            if (endQuote < 0) return "";
            return json.substring(startQuote + 1, endQuote);
        } catch (Exception e) {
            return "";
        }
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() > maxLen ? text.substring(0, maxLen) + "..." : text;
    }
}
