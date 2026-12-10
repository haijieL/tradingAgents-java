package com.tradingagents.api;

import com.tradingagents.api.dto.AnalysisRequest;
import com.tradingagents.api.dto.AnalysisResponse;
import com.tradingagents.api.entity.AnalysisReport;
import com.tradingagents.api.repository.AnalysisReportRepository;
import com.tradingagents.api.repository.GraphCheckpointRepository;
import com.tradingagents.core.event.GraphEvent;
import com.tradingagents.core.graph.DbCheckpointSaver;
import com.tradingagents.core.graph.GraphFingerprint;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 分析服务 - 编排数据准备 + RAG经验召回 + 单图执行（SAA StateGraph）+ 断点续连 + 报告持久化。
 * 断点双轨：native 轨 = SAA 框架级边界 checkpoint + withResume 续跑（指纹护栏拒绝异构图）；
 * 快照轨 = analysis_report.stage + state_snapshot JSON（键名与旧快照兼容），resume 通过入口
 * 条件边路由（StateKeys.RESUME_STAGE）跳过已完成阶段——旧报告无 checkpoint 行时行为不变。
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
    private final GraphCheckpointRepository checkpointRepository;
    private final AgentMemoryService memoryService;
    /** Boot 4.2 自动装配的 Jackson 3 mapper（java.time 内建、ISO 默认），快照序列化与 SSE 同源 */
    private final JsonMapper jsonMapper;

    public AnalysisService(PipelineService pipelineService,
                           MarketDataService marketDataService,
                           EastmoneyNewsProvider newsProvider,
                           EastmoneyFundamentalProvider fundamentalProvider,
                           MarketSentimentProvider sentimentProvider,
                           ClsTelegraphProvider clsProvider,
                           TencentDataProvider tencentProvider,
                           AnalysisReportRepository reportRepository,
                           GraphCheckpointRepository checkpointRepository,
                           AgentMemoryService memoryService,
                           JsonMapper jsonMapper) {
        this.pipelineService = pipelineService;
        this.marketDataService = marketDataService;
        this.newsProvider = newsProvider;
        this.fundamentalProvider = fundamentalProvider;
        this.sentimentProvider = sentimentProvider;
        this.clsProvider = clsProvider;
        this.tencentProvider = tencentProvider;
        this.reportRepository = reportRepository;
        this.checkpointRepository = checkpointRepository;
        this.memoryService = memoryService;
        this.jsonMapper = jsonMapper;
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

            GraphRunResult runResult = executeGraphWithCheckpoint(state, eventListener, 0, report, false);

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
            AgentState state = restoreState(report, eventListener);
            int resumeStage = getResumeStageIndex(report.getStage(), state.getEnabledAgents());

            log.info("Resuming analysis for {} from stage {} (index={})",
                    report.getStockCode(), report.getStage(), resumeStage);

            GraphRunResult runResult = executeGraphWithCheckpoint(state, eventListener, resumeStage, report, true);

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

    /**
     * 断点双轨：
     * <ul>
     *   <li><b>native 轨</b>：resume 且 {@code graph_checkpoint} 行存在 且 建图指纹与落库一致 →
     *       框架从最新边界 checkpoint 续跑（withResume + 空 inputs，restoreState 仅提供
     *       enabledAgents/stockCode/tokenSeed 与断点回调）。指纹不一致（pipeline 热更新/
     *       enabledAgents 变更）拒绝续跑；行缺失/损坏回退快照轨。</li>
     *   <li><b>快照轨</b>：restoreState 重建键子集 + getResumeStageIndex 反查 +
     *       RESUME_STAGE 入口路由（行为与无 checkpoint 机制时逐字节一致）。</li>
     * </ul>
     * 阶段完成回调两轨共用：native 续跑时被跳过阶段的屏障不触发，回调自然从续跑阶段开始写
     * {@code analysis_report.stage}/快照——前端契约不动。
     */
    private GraphRunResult executeGraphWithCheckpoint(AgentState state, Consumer<GraphEvent> listener,
                                                     int startFrom, AnalysisReport report, boolean resuming) {
        RunMetrics metrics = new RunMetrics();
        metrics.addTokens(state.getTokenSeed());
        GraphRunContext run = new GraphRunContext(listener, metrics, (stageIndex, stageId, data) -> {
            try {
                report.setStage(stageId);
                report.setStateSnapshot(serializeState(data, metrics));
                report.setStockName(StateKeys.str(data, StateKeys.STOCK_NAME));
                applyDecisionFields(report, data);
                reportRepository.save(report);
                log.info("Checkpoint saved: stage={} (index={})", stageId, stageIndex);
            } catch (Exception e) {
                log.warn("Failed to save checkpoint at stage {}", stageId, e);
            }
        });

        SaaPipelineGraph pipeline = pipelineService.buildGraph(state.getEnabledAgents(), run);
        String fingerprint = GraphFingerprint.of(pipeline.stages());
        String threadId = SaaGraphRunner.threadIdFor(report.getId());
        DbCheckpointSaver saver = DbCheckpointSaver.forStageBoundaries(checkpointRepository, jsonMapper, pipeline.stages());

        if (resuming) {
            boolean rowPresent = saver.get(threadId).isPresent();
            boolean fingerprintMatched = fingerprint.equals(report.getGraphFingerprint());
            if (rowPresent && !fingerprintMatched) {
                // 拒绝续跑在 buildGraph 之后、图执行之前——不烧 token
                throw new IllegalStateException(
                        "图拓扑已变化（graph_fingerprint 不一致），原生断点续跑不可用，请重新发起分析；"
                                + "stored=" + report.getGraphFingerprint() + " current=" + fingerprint);
            }
            if (rowPresent) {
                log.info("Native checkpoint resume for report {} (thread={}, fingerprint matched)", report.getId(), threadId);
                // checkpoint.state 是真相源，续跑 inputs 必须为空；RESUME_STAGE 路由键在 resume 下无效（入口路由不遍历）
                SaaGraphRunner runner = new SaaGraphRunner(pipeline, run, state.getStockCode(), threadId, saver);
                return new GraphRunResult(runner.invoke(Map.of(), true), metrics);
            }
            log.info("No native checkpoint row for report {} — falling back to snapshot resume (stage={})",
                    report.getId(), report.getStage());
        }

        report.setGraphFingerprint(fingerprint);
        Map<String, Object> inputs = state.toInputs();
        inputs.put(StateKeys.RESUME_STAGE, startFrom);

        SaaGraphRunner runner = new SaaGraphRunner(pipeline, run, state.getStockCode(), threadId, saver);
        return new GraphRunResult(runner.invoke(inputs), metrics);
    }

    private void finalizeReport(AnalysisReport report, Map<String, Object> data,
                                RunMetrics metrics, long totalMs) {
        report.setStatus("COMPLETED");
        report.setDurationMs(totalMs);
        applyDecisionFields(report, data);
        report.setBullArguments(AnalysisResponse.bullBearHistory(data));
        report.setBearArguments(String.join("\n\n---\n\n", strList(data, StateKeys.BEAR_ARGUMENTS)));
        report.setRiskDebate(AnalysisResponse.riskDebateHistory(data));
        report.setRecalledMemories(StateKeys.str(data, StateKeys.RECALLED_MEMORIES));
        report.setTotalTokens(metrics.totalTokens());
        applyModelMetadata(report, metrics);
        report.setStateSnapshot(null);
    }

    /**
     * 运行期真实解析的模型元数据 → 报告列。
     * 决策类节点计入 deep_model，其余（分析/辩论）计入 quick_model；同类多个模型逗号并列。
     * 度量为空（无节点成功执行）时保持列原值（null）。
     */
    private void applyModelMetadata(AnalysisReport report, RunMetrics metrics) {
        Set<String> providers = new LinkedHashSet<>();
        Set<String> quick = new LinkedHashSet<>();
        Set<String> deep = new LinkedHashSet<>();
        for (RunMetrics.NodeModelInfo info : metrics.nodeModels().values()) {
            if (info.providerType() != null && !info.providerType().isBlank()) {
                providers.add(info.providerType());
            }
            if (info.modelName() != null && !info.modelName().isBlank()) {
                (info.deep() ? deep : quick).add(info.modelName());
            }
        }
        report.setModelProvider(fit(String.join(",", providers), 30));
        report.setQuickModel(fit(String.join(",", quick), 50));
        report.setDeepModel(fit(String.join(",", deep), 50));
    }

    /** 列宽兜底（analysis_report.model_provider/quick_model/deep_model 有 30/50/50 限宽） */
    private static String fit(String value, int max) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    /** 图终态 → 报告列的共有映射（阶段断点回调与 finalizeReport 共用同一 StateKeys→列 对照） */
    private void applyDecisionFields(AnalysisReport report, Map<String, Object> data) {
        report.setMarketReport(StateKeys.str(data, StateKeys.MARKET_REPORT));
        report.setNewsReport(StateKeys.str(data, StateKeys.NEWS_REPORT));
        report.setSocialReport(StateKeys.str(data, StateKeys.SOCIAL_REPORT));
        report.setFundamentalReport(StateKeys.str(data, StateKeys.FUNDAMENTAL_REPORT));
        report.setResearchDecision(StateKeys.str(data, StateKeys.RESEARCH_DECISION));
        report.setTradeDecision(StateKeys.str(data, StateKeys.TRADE_DECISION));
        report.setFinalDecision(StateKeys.str(data, StateKeys.FINAL_DECISION));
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

    /** resume 重载上下文的K线条数 */
    private static final int RESUME_KLINE_DAYS = 120;

    /**
     * 数据准备 - 注册股票 + K线同步 + 市场上下文装载 + RAG经验记忆召回
     */
    private AgentState prepareState(AnalysisRequest request, Consumer<GraphEvent> listener) {
        String code = request.stockCode();
        int days = request.getKlineDaysOrDefault();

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

        // 2-9. 行情/消息面/基本面/风控/情绪/宏观上下文（与 resume 共用同一装载器）
        loadMarketContexts(state, code, stockInfo.getName(), days, listener);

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

    /**
     * 市场/消息面/基本面上下文装载——首跑与 resume 共用同一口径：同一批数据源、同一构建函数。
     * 各数据源独立容错：单个源失败仅影响本项，上下文键写占位文本（模板条件段渲染失败说明而非静默缺失），
     * listener 可用时补发 DATA_WARNING。
     */
    private void loadMarketContexts(AgentState state, String code, String stockName, int days,
                                    Consumer<GraphEvent> listener) {
        String secid = EastmoneyDataProvider.toSecid(code);

        // 多级别K线上下文 (日线+周线+月线)
        state.putContext(StateKeys.KLINE_CONTEXT, marketDataService.buildMultiTimeframeContext(code, days));

        // 多级别技术指标 (日线+周线+月线)
        state.putContext(StateKeys.TECHNICAL_INDICATORS, marketDataService.buildMultiTimeframeIndicators(code, days));

        // 量价关系数据
        String volumePrice = marketDataService.buildVolumePriceContext(code, days);
        if (volumePrice != null) {
            state.putContext(StateKeys.VOLUME_PRICE_CONTEXT, volumePrice);
        }

        // 新闻数据 (个股+行业近一周)
        try {
            String newsContext = newsProvider.buildNewsContext(code, stockName);
            if (newsContext != null) {
                state.putContext(StateKeys.NEWS_CONTEXT, newsContext);
                log.info("News context loaded for {}: {} chars", code, newsContext.length());
            }
        } catch (Exception e) {
            dataSourceFailed(state, listener, code, "新闻", e.getMessage(), StateKeys.NEWS_CONTEXT);
        }

        // 基本面数据 (估值+财务指标) + 风控数据 — 同一份快照复用, 单次装载只请求东财一次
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
                    industry = fd.industry;   // 供板块过滤使用
                }
                String riskContext = fundamentalProvider.buildRiskContext(fd);
                if (riskContext != null) {
                    state.putContext(StateKeys.RISK_DATA, riskContext);
                }
            } else {
                dataSourceFailed(state, listener, code, "基本面", "接口无数据",
                        StateKeys.FUNDAMENTAL_DATA, StateKeys.RISK_DATA);
            }
        } catch (Exception e) {
            dataSourceFailed(state, listener, code, "基本面/风控", e.getMessage(),
                    StateKeys.FUNDAMENTAL_DATA, StateKeys.RISK_DATA);
        }

        // 全市场情绪数据 (涨跌家数) + 板块数据
        try {
            String sentimentContext = sentimentProvider.buildSentimentContext();
            if (sentimentContext != null) {
                state.putContext(StateKeys.MARKET_SENTIMENT_CONTEXT, sentimentContext);
                log.info("Market sentiment context loaded");
            } else {
                dataSourceFailed(state, listener, code, "市场情绪", "无可用数据", StateKeys.MARKET_SENTIMENT_CONTEXT);
            }
            String sectorContext = sentimentProvider.buildSectorContext(industry);
            if (sectorContext != null) {
                state.putContext(StateKeys.SECTOR_CONTEXT, sectorContext);
            }
        } catch (Exception e) {
            dataSourceFailed(state, listener, code, "市场情绪/板块", e.getMessage(),
                    StateKeys.MARKET_SENTIMENT_CONTEXT, StateKeys.SECTOR_CONTEXT);
        }

        // 大盘指数近期走势
        try {
            String indexContext = tencentProvider.buildIndexTrendContext();
            if (indexContext != null) {
                state.putContext(StateKeys.INDEX_TREND_CONTEXT, indexContext);
            } else {
                dataSourceFailed(state, listener, code, "大盘指数", "无数据", StateKeys.INDEX_TREND_CONTEXT);
            }
        } catch (Exception e) {
            dataSourceFailed(state, listener, code, "大盘指数", e.getMessage(), StateKeys.INDEX_TREND_CONTEXT);
        }

        // 财联社宏观快讯 (24h 全量，供消息面 Agent 做宏观大势分析)
        try {
            String macroNewsContext = clsProvider.buildMacroNewsContext();
            if (macroNewsContext != null) {
                state.putContext(StateKeys.MACRO_NEWS_CONTEXT, macroNewsContext);
                log.info("Macro news context loaded ({} chars)", macroNewsContext.length());
            }
        } catch (Exception e) {
            dataSourceFailed(state, listener, code, "宏观快讯", e.getMessage(), StateKeys.MACRO_NEWS_CONTEXT);
        }
    }

    /** 数据源失败兜底：上下文键写占位文本（模板 {{if}} 段渲染失败说明而非静默缺失），listener 可用时补发 DATA_WARNING */
    private void dataSourceFailed(AgentState state, Consumer<GraphEvent> listener, String code,
                                  String item, String reason, String... contextKeys) {
        String placeholder = "（本项数据获取失败：" + (reason == null || reason.isBlank() ? "原因未知" : reason) + "）";
        for (String key : contextKeys) {
            state.putContext(key, placeholder);
        }
        log.warn("[{}] {} 数据获取失败: {}", code, item, reason);
        if (listener != null) {
            listener.accept(GraphEvent.warning(code, item + "获取失败，本项分析将缺少该数据"));
        }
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
            return jsonMapper.writeValueAsString(snapshot);
        } catch (Exception e) {
            log.warn("Failed to serialize state", e);
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private AgentState restoreState(AnalysisReport report, Consumer<GraphEvent> listener) {
        AgentState state = new AgentState(report.getStockCode());
        state.setStockName(report.getStockName());

        if (report.getStateSnapshot() != null && !report.getStateSnapshot().isBlank()) {
            try {
                Map<String, Object> snapshot = jsonMapper.readValue(report.getStateSnapshot(), Map.class);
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

        // 重新加载数据上下文 (数据可能已更新)——与首跑共用同一装载器、同一口径
        loadMarketContexts(state, report.getStockCode(), report.getStockName(), RESUME_KLINE_DAYS, listener);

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
