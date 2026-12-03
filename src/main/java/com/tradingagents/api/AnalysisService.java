package com.tradingagents.api;

import com.tradingagents.api.dto.AnalysisRequest;
import com.tradingagents.api.dto.AnalysisResponse;
import com.tradingagents.api.entity.AnalysisReport;
import com.tradingagents.api.repository.AnalysisReportRepository;
import com.tradingagents.core.event.GraphEvent;
import com.tradingagents.core.graph.GraphRunContext;
import com.tradingagents.core.graph.PipelineService;
import com.tradingagents.core.graph.RunMetrics;
import com.tradingagents.core.graph.SaaGraphRunner;
import com.tradingagents.core.graph.SaaPipelineGraph;
import com.tradingagents.core.graph.StageSpec;
import com.tradingagents.core.graph.StateKeys;
import com.tradingagents.core.state.AgentState;
import com.tradingagents.data.entity.StockInfo;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.EastmoneyFundamentalProvider;
import com.tradingagents.data.provider.EastmoneyNewsProvider;
import com.tradingagents.data.provider.MarketSentimentProvider;
import com.tradingagents.data.provider.ClsTelegraphProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.data.service.MarketDataService;
import com.tradingagents.memory.AgentMemoryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 分析服务 - 编排数据准备 + RAG经验召回 + 单图执行（SAA StateGraph）+ 断点续连 + 报告持久化。
 * 断点契约不变：analysis_report.stage + state_snapshot JSON（键名与旧快照兼容），
 * resume 通过入口条件边路由（StateKeys.RESUME_STAGE）跳过已完成阶段。
 */
@Service
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    private final PipelineService pipelineService;
    private final MarketDataService marketDataService;
    private final EastmoneyNewsProvider newsProvider;
    private final EastmoneyFundamentalProvider fundamentalProvider;
    private final MarketSentimentProvider sentimentProvider;
    private final ClsTelegraphProvider clsProvider;
    private final TencentDataProvider tencentProvider;
    private final AnalysisReportRepository reportRepository;
    private final AgentMemoryService memoryService;
    private final ObjectMapper objectMapper;

    public AnalysisService(PipelineService pipelineService,
                           MarketDataService marketDataService,
                           EastmoneyNewsProvider newsProvider,
                           EastmoneyFundamentalProvider fundamentalProvider,
                           MarketSentimentProvider sentimentProvider,
                           ClsTelegraphProvider clsProvider,
                           TencentDataProvider tencentProvider,
                           AnalysisReportRepository reportRepository,
                           AgentMemoryService memoryService) {
        this.pipelineService = pipelineService;
        this.marketDataService = marketDataService;
        this.newsProvider = newsProvider;
        this.fundamentalProvider = fundamentalProvider;
        this.sentimentProvider = sentimentProvider;
        this.clsProvider = clsProvider;
        this.tencentProvider = tencentProvider;
        this.reportRepository = reportRepository;
        this.memoryService = memoryService;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    /** 单次执行的产物：图终态数据 + 执行度量 */
    private record GraphRunResult(Map<String, Object> data, RunMetrics metrics) {}

    /**
     * 执行完整分析 (流式，带事件回调 + 断点保存)
     */
    public AnalysisResponse analyzeWithEvents(AnalysisRequest request, Consumer<GraphEvent> eventListener) {
        long start = System.currentTimeMillis();

        AnalysisReport report = new AnalysisReport();
        report.setStockCode(request.stockCode());
        report.setStatus("RUNNING");
        reportRepository.save(report);

        try {
            AgentState state = prepareState(request, eventListener);
            report.setStockName(state.getStockName());
            report.setRecalledMemories(state.getContext(StateKeys.RECALLED_MEMORIES));

            GraphRunResult runResult = executeGraphWithCheckpoint(state, eventListener, 0, report);

            long totalMs = System.currentTimeMillis() - start;
            AnalysisResponse response = AnalysisResponse.from(runResult.data(), runResult.metrics(),
                    totalMs, report.getId(), state.getAnalysisTime());

            finalizeReport(report, runResult.data(), runResult.metrics(), totalMs);
            reportRepository.save(report);

            storeMemory(runResult.data());

            return response;
        } catch (Exception e) {
            report.setStatus("FAILED");
            report.setDurationMs(System.currentTimeMillis() - start);
            reportRepository.save(report);
            log.error("Analysis failed for {}, report id={} saved as FAILED", request.stockCode(), report.getId(), e);
            throw e;
        }
    }

    /**
     * 断点续连 - 从上次失败的阶段继续
     */
    public AnalysisResponse resumeWithEvents(Long reportId, Consumer<GraphEvent> eventListener) {
        AnalysisReport report = reportRepository.findById(reportId)
                .orElseThrow(() -> new RuntimeException("Report not found: " + reportId));

        if ("COMPLETED".equals(report.getStatus())) {
            throw new RuntimeException("Report already completed");
        }

        long start = System.currentTimeMillis();
        report.setStatus("RUNNING");
        reportRepository.save(report);

        try {
            AgentState state = restoreState(report);
            int resumeStage = getResumeStageIndex(report.getStage(), state.getEnabledAgents());

            log.info("Resuming analysis for {} from stage {} (index={})",
                    report.getStockCode(), report.getStage(), resumeStage);

            GraphRunResult runResult = executeGraphWithCheckpoint(state, eventListener, resumeStage, report);

            long totalMs = System.currentTimeMillis() - start;
            AnalysisResponse response = AnalysisResponse.from(runResult.data(), runResult.metrics(),
                    totalMs, report.getId(), state.getAnalysisTime());

            finalizeReport(report, runResult.data(), runResult.metrics(), totalMs);
            reportRepository.save(report);
            storeMemory(runResult.data());

            return response;
        } catch (Exception e) {
            report.setStatus("FAILED");
            report.setDurationMs(System.currentTimeMillis() - start);
            reportRepository.save(report);
            throw e;
        }
    }

    /**
     * 同步分析 (无事件)
     */
    public AnalysisResponse analyze(AnalysisRequest request) {
        return analyzeWithEvents(request, null);
    }

    // ===== 内部方法 =====

    private GraphRunResult executeGraphWithCheckpoint(AgentState state, Consumer<GraphEvent> listener,
                                                     int startFrom, AnalysisReport report) {
        RunMetrics metrics = new RunMetrics();
        metrics.addTokens(state.getTokenSeed());
        GraphRunContext run = new GraphRunContext(listener, metrics, (stageIndex, stageId, data) -> {
            try {
                report.setStage(stageId);
                report.setStateSnapshot(serializeState(data, metrics));
                report.setStockName(StateKeys.str(data, StateKeys.STOCK_NAME));
                report.setMarketReport(StateKeys.str(data, StateKeys.MARKET_REPORT));
                report.setNewsReport(StateKeys.str(data, StateKeys.NEWS_REPORT));
                report.setSocialReport(StateKeys.str(data, StateKeys.SOCIAL_REPORT));
                report.setFundamentalReport(StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT));
                report.setResearchDecision(StateKeys.str(data, StateKeys.RESEARCH_DECISION));
                report.setTradeDecision(StateKeys.str(data, StateKeys.TRADE_DECISION));
                report.setFinalDecision(StateKeys.str(data, StateKeys.FINAL_DECISION));
                reportRepository.save(report);
                log.info("Checkpoint saved: stage={} (index={})", stageId, stageIndex);
            } catch (Exception e) {
                log.warn("Failed to save checkpoint at stage {}", stageId, e);
            }
        });

        SaaPipelineGraph pipeline = pipelineService.buildGraph(state.getEnabledAgents(), run);
        Map<String, Object> inputs = state.toInputs();
        inputs.put(StateKeys.RESUME_STAGE, startFrom);

        SaaGraphRunner runner = new SaaGraphRunner(pipeline, run, state.getStockCode());
        return new GraphRunResult(runner.invoke(inputs), metrics);
    }

    private void finalizeReport(AnalysisReport report, Map<String, Object> data,
                                RunMetrics metrics, long totalMs) {
        report.setStatus("COMPLETED");
        report.setDurationMs(totalMs);
        report.setMarketReport(StateKeys.str(data, StateKeys.MARKET_REPORT));
        report.setNewsReport(StateKeys.str(data, StateKeys.NEWS_REPORT));
        report.setSocialReport(StateKeys.str(data, StateKeys.SOCIAL_REPORT));
        report.setFundamentalReport(StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT));
        report.setBullArguments(AnalysisResponse.bullBearHistory(data));
        report.setBearArguments(String.join("\n\n---\n\n", strList(data, StateKeys.BEAR_ARGUMENTS)));
        report.setResearchDecision(StateKeys.str(data, StateKeys.RESEARCH_DECISION));
        report.setTradeDecision(StateKeys.str(data, StateKeys.TRADE_DECISION));
        report.setRiskDebate(AnalysisResponse.riskDebateHistory(data));
        report.setFinalDecision(StateKeys.str(data, StateKeys.FINAL_DECISION));
        report.setRecalledMemories(StateKeys.str(data, StateKeys.RECALLED_MEMORIES));
        report.setTotalTokens(metrics.totalTokens());
        report.setModelProvider("openai");
        report.setQuickModel("qwen3.7-plus");
        report.setDeepModel("qwen3.7-plus");
        report.setStateSnapshot(null);
    }

    private void storeMemory(Map<String, Object> data) {
        try {
            String direction = extractDecisionDirection(data);
            String situation = buildSituationSnapshot(data);
            // 构建有意义的决策摘要：投资决策核心逻辑 + 风控裁定
            String decisionSummary = buildDecisionSummary(data);
            memoryService.storeSituationMemory(
                    StateKeys.str(data, StateKeys.STOCK_CODE), StateKeys.str(data, StateKeys.STOCK_NAME),
                    situation, direction, decisionSummary);
        } catch (Exception e) {
            log.warn("Failed to store memory for {}", StateKeys.str(data, StateKeys.STOCK_CODE), e);
        }
    }

    private String buildDecisionSummary(Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        // 从辩论裁定中提取研究方向结论
        String rd = StateKeys.str(data, StateKeys.RESEARCH_DECISION);
        if (rd != null) {
            int idx = rd.indexOf("### 研究方向结论");
            if (idx < 0) idx = rd.indexOf("## 研究方向结论");
            if (idx >= 0) {
                sb.append(truncate(rd.substring(idx), 200)).append("\n");
            } else {
                sb.append(truncate(rd, 200)).append("\n");
            }
        }
        // 从CIO最终决策中提取交易计划
        String fd = StateKeys.str(data, StateKeys.FINAL_DECISION);
        if (fd != null) {
            int idx = fd.indexOf("### 最终交易决策");
            if (idx < 0) idx = fd.indexOf("## 最终交易决策");
            if (idx >= 0) {
                sb.append("CIO决策: ").append(truncate(fd.substring(idx), 150));
            } else {
                sb.append("CIO决策: ").append(truncate(fd, 150));
            }
        }
        return sb.toString();
    }

    /**
     * 数据准备 - 多级别K线 + 新闻 + 基本面 + 风控数据 + RAG记忆
     */
    private AgentState prepareState(AnalysisRequest request, Consumer<GraphEvent> listener) {
        String code = request.stockCode();
        int days = request.getKlineDaysOrDefault();
        String secid = EastmoneyDataProvider.toSecid(code);

        // 1. 注册股票 + 确保多级别K线可用 (库优先: 数量充足且不陈旧才跳过东财同步)
        StockInfo stockInfo = marketDataService.registerStock(code);
        marketDataService.ensureKlineData(code, days);
        if (!marketDataService.hasKlineData(code)) {
            log.warn("No kline data available for {} - Eastmoney API may be unreachable", code);
            if (listener != null) {
                listener.accept(GraphEvent.warning(code, "K线数据同步失败（东方财富API可能暂时不可达），分析结果可能不准确"));
            }
        }

        AgentState state = new AgentState(code);
        state.setStockName(stockInfo.getName());
        state.setEnabledAgents(request.enabledAgents());

        // 2. 多级别K线上下文 (日线+周线+月线)
        String multiTimeframe = marketDataService.buildMultiTimeframeContext(code, days);
        state.putContext(StateKeys.KLINE_CONTEXT, multiTimeframe);

        // 3. 多级别技术指标 (日线+周线+月线)
        String indicators = marketDataService.buildMultiTimeframeIndicators(code, days);
        state.putContext(StateKeys.TECHNICAL_INDICATORS, indicators);

        // 4. 量价关系数据
        String volumePrice = marketDataService.buildVolumePriceContext(code, days);
        if (volumePrice != null) {
            state.putContext(StateKeys.VOLUME_PRICE_CONTEXT, volumePrice);
        }

        // 5. 新闻数据 (个股+行业近一周)
        try {
            String newsContext = newsProvider.buildNewsContext(code, stockInfo.getName());
            if (newsContext != null) {
                state.putContext(StateKeys.NEWS_CONTEXT, newsContext);
                log.info("News context loaded for {}: {} chars", code, newsContext.length());
            }
        } catch (Exception e) {
            log.warn("Failed to fetch news for {}: {}", code, e.getMessage());
        }

        // 6. 基本面数据 (估值+财务指标) + 7. 风控数据 — 同一份快照复用, 单次分析只请求东财一次
        String industry = "";
        try {
            var fd = fundamentalProvider.fetchFundamentalData(secid);
            if (fd != null) {
                String fundamentalContext = fundamentalProvider.buildFundamentalContext(fd);
                if (fundamentalContext != null) {
                    state.putContext(StateKeys.FUNDAMENTAL_DATA, fundamentalContext);
                    log.info("Fundamental data loaded for {}", code);
                }
                if (fd.industry != null) {
                    industry = fd.industry;   // 供 CLS 过滤使用
                }
                String riskContext = fundamentalProvider.buildRiskContext(fd);
                if (riskContext != null) {
                    state.putContext(StateKeys.RISK_DATA, riskContext);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to fetch fundamental/risk data for {}: {}", code, e.getMessage());
        }

        // 8. 全市场情绪数据 (涨跌家数)
        try {
            String sentimentContext = sentimentProvider.buildSentimentContext();
            if (sentimentContext != null) {
                state.putContext(StateKeys.MARKET_SENTIMENT_CONTEXT, sentimentContext);
                log.info("Market sentiment context loaded");
            }
            // 板块数据
            String sectorContext = sentimentProvider.buildSectorContext(industry);
            if (sectorContext != null) {
                state.putContext(StateKeys.SECTOR_CONTEXT, sectorContext);
            }
            // 大盘指数近期走势
            try {
                StringBuilder indexSb = new StringBuilder("=== 大盘指数近期走势 ===\n\n");
                String[][] indices = {{"sh000001", "上证指数"}, {"sz399006", "创业板指"}, {"sh000688", "科创50"}};
                for (String[] idx : indices) {
                    var idxRecords = tencentProvider.fetchKlineDataBySecid(idx[0], 20, 101);
                    if (!idxRecords.isEmpty()) {
                        indexSb.append(idx[1]).append("(").append(idx[0]).append("): ");
                        var last = idxRecords.get(idxRecords.size() - 1);
                        var first = idxRecords.get(0);
                        double changePct = (last.close().doubleValue() - first.close().doubleValue()) / first.close().doubleValue() * 100;
                        indexSb.append(String.format("近%d日涨跌 %.2f%% | 最新收盘 %.2f | 最高 %.2f | 最低 %.2f\n",
                                idxRecords.size(), changePct, last.close().doubleValue(),
                                idxRecords.stream().mapToDouble(r -> r.high().doubleValue()).max().orElse(0),
                                idxRecords.stream().mapToDouble(r -> r.low().doubleValue()).min().orElse(0)));
                    }
                }
                state.putContext(StateKeys.INDEX_TREND_CONTEXT, indexSb.toString());
            } catch (Exception ex) {
                log.warn("Failed to fetch index trends: {}", ex.getMessage());
            }
        } catch (Exception e) {
            log.warn("Failed to fetch market sentiment: {}", e.getMessage());
        }

        // 9. 财联社宏观快讯 (24h 全量，供消息面 Agent 做宏观大势分析)
        try {
            String macroNewsContext = clsProvider.buildMacroNewsContext();
            if (macroNewsContext != null) {
                state.putContext(StateKeys.MACRO_NEWS_CONTEXT, macroNewsContext);
                log.info("Macro news context loaded ({} chars)", macroNewsContext.length());
            }
        } catch (Exception e) {
            log.warn("Failed to fetch CLS macro news: {}", e.getMessage());
        }

        // 10. RAG经验记忆召回 (动态情境query + 两层召回: 同股票经验 + 跨股票教训)
        try {
            String recallQuery = buildRecallQuery(code, stockInfo.getName(), state);
            String memories = memoryService.recallRelevantMemories(code, recallQuery, 4);
            if (memories != null && !memories.isBlank()) {
                state.putContext(StateKeys.RECALLED_MEMORIES, memories);
                if (listener != null) {
                    listener.accept(GraphEvent.memoryRecall(code, memories));
                }
            }
        } catch (Exception e) {
            log.warn("Memory recall failed for {}", code, e);
        }

        return state;
    }

    // ===== 状态序列化/反序列化（快照 JSON 键名不变，旧快照兼容） =====

    private String serializeState(Map<String, Object> data, RunMetrics metrics) {
        try {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("stockCode", StateKeys.str(data, StateKeys.STOCK_CODE));
            snapshot.put("stockName", StateKeys.str(data, StateKeys.STOCK_NAME));
            snapshot.put("marketReport", StateKeys.str(data, StateKeys.MARKET_REPORT));
            snapshot.put("newsReport", StateKeys.str(data, StateKeys.NEWS_REPORT));
            snapshot.put("socialReport", StateKeys.str(data, StateKeys.SOCIAL_REPORT));
            snapshot.put("fundamentalReport", StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT));
            snapshot.put("bullArguments", strList(data, StateKeys.BULL_ARGUMENTS));
            snapshot.put("bearArguments", strList(data, StateKeys.BEAR_ARGUMENTS));
            snapshot.put("researchDecision", StateKeys.str(data, StateKeys.RESEARCH_DECISION));
            snapshot.put("tradeDecision", StateKeys.str(data, StateKeys.TRADE_DECISION));
            snapshot.put("riskAggressiveArgs", strList(data, StateKeys.RISK_AGGRESSIVE_ARGS));
            snapshot.put("riskConservativeArgs", strList(data, StateKeys.RISK_CONSERVATIVE_ARGS));
            snapshot.put("riskNeutralArgs", strList(data, StateKeys.RISK_NEUTRAL_ARGS));
            snapshot.put("finalDecision", StateKeys.str(data, StateKeys.FINAL_DECISION));
            snapshot.put("recalledMemories", StateKeys.str(data, StateKeys.RECALLED_MEMORIES));
            snapshot.put("enabledAgents", data.get(StateKeys.ENABLED_AGENTS));
            snapshot.put("totalTokens", metrics.totalTokens());
            return objectMapper.writeValueAsString(snapshot);
        } catch (Exception e) {
            log.warn("Failed to serialize state", e);
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private AgentState restoreState(AnalysisReport report) {
        AgentState state = new AgentState(report.getStockCode());
        state.setStockName(report.getStockName());

        if (report.getStateSnapshot() != null && !report.getStateSnapshot().isBlank()) {
            try {
                Map<String, Object> snapshot = objectMapper.readValue(report.getStateSnapshot(), Map.class);
                state.setStockName((String) snapshot.getOrDefault("stockName", report.getStockName()));
                putContext(state, snapshot, "marketReport", StateKeys.MARKET_REPORT);
                putContext(state, snapshot, "newsReport", StateKeys.NEWS_REPORT);
                putContext(state, snapshot, "socialReport", StateKeys.SOCIAL_REPORT);
                putContext(state, snapshot, "fundamentalReport", StateKeys.FUNDAMENTAL_REPORT);
                putContext(state, snapshot, "researchDecision", StateKeys.RESEARCH_DECISION);
                putContext(state, snapshot, "tradeDecision", StateKeys.TRADE_DECISION);
                putContext(state, snapshot, "finalDecision", StateKeys.FINAL_DECISION);
                putContext(state, snapshot, "recalledMemories", StateKeys.RECALLED_MEMORIES);
                // 旧快照无此 key → null → 全量建图，向后兼容
                if (snapshot.get("enabledAgents") instanceof List<?> keys) {
                    state.setEnabledAgents(keys.stream().map(String::valueOf).toList());
                }

                if (snapshot.get("bullArguments") instanceof List<?> bulls) {
                    state.putContext(StateKeys.BULL_ARGUMENTS, bulls.stream().map(String::valueOf).toList());
                }
                if (snapshot.get("bearArguments") instanceof List<?> bears) {
                    state.putContext(StateKeys.BEAR_ARGUMENTS, bears.stream().map(String::valueOf).toList());
                }
                if (snapshot.get("riskAggressiveArgs") instanceof List<?> args) {
                    state.putContext(StateKeys.RISK_AGGRESSIVE_ARGS, args.stream().map(String::valueOf).toList());
                }
                if (snapshot.get("riskConservativeArgs") instanceof List<?> args) {
                    state.putContext(StateKeys.RISK_CONSERVATIVE_ARGS, args.stream().map(String::valueOf).toList());
                }
                if (snapshot.get("riskNeutralArgs") instanceof List<?> args) {
                    state.putContext(StateKeys.RISK_NEUTRAL_ARGS, args.stream().map(String::valueOf).toList());
                }
                if (snapshot.get("totalTokens") instanceof Number tokens) {
                    state.setTokenSeed(tokens.intValue());
                }

                log.info("State restored from snapshot for {}", report.getStockCode());
            } catch (Exception e) {
                log.warn("Failed to restore state from snapshot, starting fresh", e);
            }
        }

        // 重新加载数据上下文 (数据可能已更新)
        String code = report.getStockCode();
        String secid = EastmoneyDataProvider.toSecid(code);

        String multiTimeframe = marketDataService.buildMultiTimeframeContext(code, 120);
        state.putContext(StateKeys.KLINE_CONTEXT, multiTimeframe);

        String indicators = marketDataService.buildIndicatorSummary(code, 120);
        state.putContext(StateKeys.TECHNICAL_INDICATORS, indicators);

        String volumePrice = marketDataService.buildVolumePriceContext(code, 120);
        if (volumePrice != null) state.putContext(StateKeys.VOLUME_PRICE_CONTEXT, volumePrice);

        try {
            String newsContext = newsProvider.buildNewsContext(code, report.getStockName());
            if (newsContext != null) state.putContext(StateKeys.NEWS_CONTEXT, newsContext);
        } catch (Exception ignored) {}

        try {
            // 快照只拉一次, 基本面/风控上下文复用同一份 fd
            var fd = fundamentalProvider.fetchFundamentalData(secid);
            if (fd != null) {
                String fundamentalContext = fundamentalProvider.buildFundamentalContext(fd);
                if (fundamentalContext != null) state.putContext(StateKeys.FUNDAMENTAL_DATA, fundamentalContext);
                String riskContext = fundamentalProvider.buildRiskContext(fd);
                if (riskContext != null) state.putContext(StateKeys.RISK_DATA, riskContext);
            }
        } catch (Exception ignored) {}

        try {
            String sentimentContext = sentimentProvider.buildSentimentContext();
            if (sentimentContext != null) state.putContext(StateKeys.MARKET_SENTIMENT_CONTEXT, sentimentContext);
        } catch (Exception ignored) {}

        try {
            String macroNewsContext = clsProvider.buildMacroNewsContext();
            if (macroNewsContext != null) state.putContext(StateKeys.MACRO_NEWS_CONTEXT, macroNewsContext);
        } catch (Exception ignored) {}

        return state;
    }

    private void putContext(AgentState state, Map<String, Object> snapshot, String snapshotKey, String stateKey) {
        Object value = snapshot.get(snapshotKey);
        if (value != null) {
            state.putContext(stateKey, value.toString());
        }
    }

    private List<String> strList(Map<String, Object> data, String key) {
        Object v = data.get(key);
        return v instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    /**
     * 断点保存的是过滤后图的阶段 id（stage_<stageOrder>），续连时必须用同一过滤条件重建阶段
     * 注册表再反查索引，否则被剔除阶段造成的序号缺口会把剩余阶段整体跳过
     */
    private int getResumeStageIndex(String stageId, List<String> enabledAgents) {
        if (stageId == null) return 0;
        for (StageSpec spec : pipelineService.loadStageSpecs(enabledAgents)) {
            if (spec.id().equals(stageId)) {
                return spec.index() + 1;
            }
        }
        return 0;
    }

    /**
     * 构建结构化市场情境快照（用于记忆存储）
     * 包含技术指标摘要 + 市场情绪，比原来的纯文本截断更有语义价值
     */
    private String buildSituationSnapshot(Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        sb.append("时间: ").append(StateKeys.str(data, StateKeys.ANALYSIS_TIME)).append("\n");

        String indicators = StateKeys.str(data, StateKeys.TECHNICAL_INDICATORS);
        if (indicators != null && !indicators.isBlank()) {
            sb.append("技术面: ").append(truncate(indicators, 300)).append("\n");
        }
        String sentiment = StateKeys.str(data, StateKeys.MARKET_SENTIMENT_CONTEXT);
        if (sentiment != null && !sentiment.isBlank()) {
            sb.append("市场情绪: ").append(truncate(sentiment, 150)).append("\n");
        }
        String researchDecision = StateKeys.str(data, StateKeys.RESEARCH_DECISION);
        if (researchDecision != null) {
            sb.append("研究判断: ").append(truncate(researchDecision, 200)).append("\n");
        }
        return sb.toString();
    }

    /**
     * 动态生成召回query - 基于当前市场情境而非固定文本
     * 从已加载的技术指标和市场情绪中提取关键特征
     */
    private String buildRecallQuery(String code, String name, AgentState state) {
        StringBuilder query = new StringBuilder();
        query.append("股票").append(code).append("(").append(name).append(") ");

        String indicators = state.getContext(StateKeys.TECHNICAL_INDICATORS);
        if (indicators != null && !indicators.isBlank()) {
            query.append(truncate(indicators, 250)).append(" ");
        }
        String sentiment = state.getContext(StateKeys.MARKET_SENTIMENT_CONTEXT);
        if (sentiment != null && !sentiment.isBlank()) {
            query.append(truncate(sentiment, 100));
        }

        String result = query.toString().trim();
        return result.length() > 500 ? result.substring(0, 500) : result;
    }

    /**
     * 决策方向判定：优先读结构化输出写入的 state 键（TradeDecision），
     * 归一化为标准方向词；fallback 保留关键词匹配（结构化解析失败降级为纯文本时不至于中断）
     */
    private String extractDecisionDirection(Map<String, Object> data) {
        Object structured = data.get(StateKeys.TRADE_DECISION_DIRECTION);
        if (structured != null && !structured.toString().isBlank()) {
            String s = structured.toString();
            for (String keyword : new String[]{"买入", "卖出", "持有", "观望"}) {
                if (s.contains(keyword)) return keyword;
            }
            return s;
        }
        return extractDecisionDirectionFromText(StateKeys.str(data, StateKeys.FINAL_DECISION));
    }

    /**
     * 从最终决策文本中提取方向关键词（fallback）
     */
    private String extractDecisionDirectionFromText(String finalDecision) {
        if (finalDecision == null) return "未知";
        if (finalDecision.contains("买入")) return "买入";
        if (finalDecision.contains("卖出")) return "卖出";
        if (finalDecision.contains("持有")) return "持有";
        if (finalDecision.contains("观望")) return "观望";
        return "未知";
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        String plain = text.replaceAll("[#*\\-\\n]", " ").trim();
        return plain.length() > maxLen ? plain.substring(0, maxLen) + "..." : plain;
    }
}
