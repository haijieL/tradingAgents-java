package com.tradingagents.data.service;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.entity.KlineDaily;
import com.tradingagents.data.entity.KlineMonthly;
import com.tradingagents.data.entity.KlineWeekly;
import com.tradingagents.data.entity.StockInfo;
import com.tradingagents.data.indicator.TechnicalIndicators;
import com.tradingagents.data.provider.EastmoneyDataProvider;
import com.tradingagents.data.provider.TencentDataProvider;
import com.tradingagents.data.repository.KlineDailyRepository;
import com.tradingagents.data.repository.KlineMonthlyRepository;
import com.tradingagents.data.repository.KlineWeeklyRepository;
import com.tradingagents.data.repository.StockInfoRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * 行情数据服务 (数据层核心入口)
 *
 * 调用点:
 *  - StockController:      getAllStocks / registerStock / syncAllTimeframes
 *  - AnalysisService:      registerStock / ensureKlineData / hasKlineData /
 *                          buildMultiTimeframeContext / buildMultiTimeframeIndicators /
 *                          buildIndicatorSummary / buildVolumePriceContext
 *  - KlineQueryTool:       buildMultiTimeframeContext / buildIndicatorSummary
 *  - PortfolioReflectionScheduler: buildMultiTimeframeContext / buildIndicatorSummary
 *  - TradingService:       (KlineDailyRepository 直查)
 */
@Slf4j
@Service
public class MarketDataService {

    private final StockInfoRepository stockRepo;
    private final KlineDailyRepository dailyRepo;
    private final KlineWeeklyRepository weeklyRepo;
    private final KlineMonthlyRepository monthlyRepo;
    private final EastmoneyDataProvider eastmoneyProvider;
    private final TencentDataProvider tencentProvider;
    private final JdbcTemplate jdbcTemplate;
    private final long kltIntervalMs;
    private final int klineStaleDays;
    private final long syncCooldownMs;
    /** 每只股票上次发起K线同步的时间戳, 30分钟冷却避免短时间内重复请求东财 */
    private final Map<String, Long> lastSyncAttemptMs = new ConcurrentHashMap<>();

    public MarketDataService(StockInfoRepository stockRepo,
                             KlineDailyRepository dailyRepo,
                             KlineWeeklyRepository weeklyRepo,
                             KlineMonthlyRepository monthlyRepo,
                             EastmoneyDataProvider eastmoneyProvider,
                             TencentDataProvider tencentProvider,
                             JdbcTemplate jdbcTemplate,
                             @Value("${trading.data.klt-interval-ms:1000}") long kltIntervalMs,
                             @Value("${trading.data.kline-stale-days:4}") int klineStaleDays,
                             @Value("${trading.data.kline-sync-cooldown-ms:1800000}") long syncCooldownMs) {
        this.stockRepo = stockRepo;
        this.dailyRepo = dailyRepo;
        this.weeklyRepo = weeklyRepo;
        this.monthlyRepo = monthlyRepo;
        this.eastmoneyProvider = eastmoneyProvider;
        this.tencentProvider = tencentProvider;
        this.jdbcTemplate = jdbcTemplate;
        this.kltIntervalMs = kltIntervalMs;
        this.klineStaleDays = klineStaleDays;
        this.syncCooldownMs = syncCooldownMs;
    }

    // ===== 股票管理 (StockController) =====

    public List<StockInfo> getAllStocks() {
        return stockRepo.findAll();
    }

    /**
     * 注册股票 (存在则直接返回，不存在则创建并补全名称/行业)
     */
    @Transactional
    public StockInfo registerStock(String code) {
        return stockRepo.findById(code).orElseGet(() -> {
            StockInfo info = new StockInfo();
            info.setCode(code);
            info.setName(eastmoneyProvider.fetchStockName(code));
            info.setMarket(code.charAt(0) == '6' || code.charAt(0) == '5' || code.charAt(0) == '9' ? "SH" : "SZ");
            info.setIndustry(eastmoneyProvider.fetchIndustry(code));
            StockInfo saved = stockRepo.save(info);
            log.info("Registered stock {} ({})", code, saved.getName());
            return saved;
        });
    }

    // ===== K线同步 (StockController / AnalysisService) =====

    /**
     * 确保分析所需K线可用: 库内数量充足且不陈旧则直接用库, 否则触发一次多级别同步。
     * 数量阈值 min(days, 30) — 截断上限, 避免上市不足 days 天的新股永远判定不足;
     * 新鲜度: 最新日线不早于 today - kline-stale-days (默认4自然日, 覆盖周末+偶发休市);
     * 同步冷却: 同股票 kline-sync-cooldown-ms (默认30分钟) 内不重复发起同步,
     * 挡住长假"数据陈旧但东财无新数据"的空转同步和短时连续分析的重复请求。
     * 判定不含周线/月线: 读取端对周/月缺失宽容, 且同步无法只补单一级别。
     *
     * @return 是否实际发起了同步 (false = 库命中或冷却中)
     */
    public boolean ensureKlineData(String code, int days) {
        if (klineDataUsable(code, days)) {
            log.info("Kline data usable in DB for {} (days={}), skip eastmoney sync", code, days);
            return false;
        }
        long now = System.currentTimeMillis();
        Long lastAttempt = lastSyncAttemptMs.get(code);
        if (lastAttempt != null && now - lastAttempt < syncCooldownMs) {
            log.info("Kline sync for {} in cooldown ({}ms since last attempt), skip", code, now - lastAttempt);
            return false;
        }
        lastSyncAttemptMs.put(code, now);
        syncAllTimeframes(code, days);
        return true;
    }

    /** 库内K线是否数量充足且不陈旧 (findRecentByCode 按交易日倒序, 首条即最新) */
    private boolean klineDataUsable(String code, int days) {
        List<KlineDaily> recent = dailyRepo.findRecentByCode(code, days);
        if (recent.size() < Math.min(days, 30)) {
            return false;
        }
        LocalDate latest = recent.get(0).getTradeDate();
        return !latest.isBefore(LocalDate.now().minusDays(klineStaleDays));
    }

    /**
     * 同步多级别K线 (日线 + 周线 + 月线, upsert)
     * 日线窗口 = days 天; 周线/月线日历窗口放大为 days*4 / days*8
     * (days 天对周线/月线仅 ~days/7、~days/30 根, 满足不了读取端 52 根周线/24 根月线的深度)
     * 东财异常/空数据自动降级腾讯备用源; 返回各级别入库条数
     * 落库为字段级合并 upsert: 新值非空才覆盖旧值, 降级源的空字段不清空已有数据
     * 相邻级别间隔 klt-interval-ms (默认1s), 降低东财突发请求风控触发概率
     */
    @Transactional
    public Map<String, Integer> syncAllTimeframes(String code, int days) {
        int daily = syncDaily(code, days);
        sleepBetweenKltRequests();
        int weekly = syncWeekly(code, days);
        sleepBetweenKltRequests();
        int monthly = syncMonthly(code, days);
        log.info("Synced all timeframes for {}: daily={}, weekly={}, monthly={}", code, daily, weekly, monthly);
        return Map.of("daily", daily, "weekly", weekly, "monthly", monthly);
    }

    private int syncDaily(String code, int days) {
        List<KlineRecord> records = fetchKlinesWithFallback(code, days, EastmoneyDataProvider.KLT_DAILY);
        return upsertKlines("kline_daily", code, records, null);
    }

    private int syncWeekly(String code, int days) {
        List<KlineRecord> records = fetchKlinesWithFallback(code, days * 4, EastmoneyDataProvider.KLT_WEEKLY);
        return upsertKlines("kline_weekly", code, records,
                date -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
    }

    private int syncMonthly(String code, int days) {
        List<KlineRecord> records = fetchKlinesWithFallback(code, days * 8, EastmoneyDataProvider.KLT_MONTHLY);
        return upsertKlines("kline_monthly", code, records, date -> date.withDayOfMonth(1));
    }

    /**
     * K线拉取: 东财优先, 异常/空数据时降级腾讯备用源 (Provider 内部已捕获异常并记日志)
     */
    private List<KlineRecord> fetchKlinesWithFallback(String code, int windowDays, int klt) {
        List<KlineRecord> records = eastmoneyProvider.fetchKlines(code, windowDays, klt);
        if (!records.isEmpty()) {
            return records;
        }
        log.warn("Eastmoney kline empty for {} klt={}, falling back to tencent", code, klt);
        List<KlineRecord> fallback = tencentProvider.fetchKlineDataBySecid(
                TencentDataProvider.toTencentCode(code), toTencentBarCount(windowDays, klt), klt);
        if (fallback.isEmpty()) {
            log.error("Both eastmoney and tencent returned no klines for {} klt={}", code, klt);
        }
        return fallback;
    }

    /** 腾讯接口按条数拉取, 由日历窗口换算为对应级别的K线根数 */
    private static int toTencentBarCount(int windowDays, int klt) {
        return switch (klt) {
            case 102 -> Math.max(windowDays / 7, 12);
            case 103 -> Math.max(windowDays / 30, 6);
            default -> windowDays;
        };
    }

    /**
     * 批量 upsert K线 (JDBC): ON CONFLICT + COALESCE 实现"新值非空才覆盖",
     * 避免降级源(腾讯不返回 amount/change_pct/amplitude/change_amt/turnover)的空字段反向清空已入库的东财数据;
     * 同时把逐行 merge(每行 SELECT+INSERT/UPDATE)收敛为一次批量提交。
     * 周线/月线的盘中未走完 bar 每次同步会换交易日日期落成新行, periodStart 非空时
     * 按周期清理批内最新 bar 之前的同周期旧行(每个周期只保留最新一根);
     * 日线以交易日自身为主键, periodStart 传 null 跳过清理。
     * 表名仅由本类固定字面量传入, 不接受外部输入
     */
    private int upsertKlines(String table, String code, List<KlineRecord> records,
                             UnaryOperator<LocalDate> periodStart) {
        if (records.isEmpty()) {
            return 0;
        }
        String sql = """
                INSERT INTO %s AS k (code, trade_date, open, high, low, close, volume, amount,
                                     change_pct, amplitude, change_amt, turnover)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (code, trade_date) DO UPDATE SET
                    open = COALESCE(EXCLUDED.open, k.open),
                    high = COALESCE(EXCLUDED.high, k.high),
                    low = COALESCE(EXCLUDED.low, k.low),
                    close = COALESCE(EXCLUDED.close, k.close),
                    volume = COALESCE(EXCLUDED.volume, k.volume),
                    amount = COALESCE(EXCLUDED.amount, k.amount),
                    change_pct = COALESCE(EXCLUDED.change_pct, k.change_pct),
                    amplitude = COALESCE(EXCLUDED.amplitude, k.amplitude),
                    change_amt = COALESCE(EXCLUDED.change_amt, k.change_amt),
                    turnover = COALESCE(EXCLUDED.turnover, k.turnover)
                """.formatted(table);
        List<Object[]> batchArgs = records.stream()
                .map(r -> new Object[]{code, r.tradeDate(), r.open(), r.high(), r.low(), r.close(),
                        r.volume() == null ? 0L : r.volume(), r.amount(), r.changePct(),
                        r.amplitude(), r.changeAmt(), r.turnover()})
                .toList();
        jdbcTemplate.batchUpdate(sql, batchArgs);
        if (periodStart != null) {
            deleteSupersededBars(table, code, records, periodStart);
        }
        return records.size();
    }

    /** 同周期内早于批内最新 bar 的行都是上一批同步留下的盘中残缺 bar */
    private void deleteSupersededBars(String table, String code, List<KlineRecord> records,
                                      UnaryOperator<LocalDate> periodStart) {
        Map<LocalDate, LocalDate> newestBarByPeriod = new HashMap<>();
        for (KlineRecord record : records) {
            newestBarByPeriod.merge(periodStart.apply(record.tradeDate()), record.tradeDate(),
                    (a, b) -> a.isAfter(b) ? a : b);
        }
        List<Object[]> args = newestBarByPeriod.entrySet().stream()
                .map(e -> new Object[]{code, e.getKey(), e.getValue()})
                .toList();
        jdbcTemplate.batchUpdate(
                "DELETE FROM %s WHERE code = ? AND trade_date >= ? AND trade_date < ?".formatted(table), args);
    }

    /** 相邻K线级别请求间隔, 打散东财的突发请求特征 */
    private void sleepBetweenKltRequests() {
        if (kltIntervalMs <= 0) {
            return;
        }
        try {
            Thread.sleep(kltIntervalMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public boolean hasKlineData(String code) {
        return dailyRepo.countByCode(code) > 0;
    }

    // ===== 上下文构建 (AnalysisService / KlineQueryTool / PortfolioReflectionScheduler) =====

    /**
     * 多级别K线上下文 (日线 + 周线 + 月线 文本)
     */
    public String buildMultiTimeframeContext(String code, int days) {
        List<KlineDaily> daily = sortedAsc(dailyRepo.findRecentByCode(code, days));
        List<KlineWeekly> weekly = weeklyRepo.findRecentByCode(code, Math.max(days / 5, 10));
        List<KlineMonthly> monthly = monthlyRepo.findRecentByCode(code, Math.max(days / 21, 6));

        if (daily.isEmpty()) {
            log.warn("No kline data for {} - run syncAllTimeframes first", code);
            return null;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== 多级别K线数据 (").append(code).append(") ===\n\n");

        sb.append("### 日线 (最近").append(daily.size()).append("个交易日)\n");
        sb.append("日期 | 开盘 | 最高 | 最低 | 收盘 | 涨跌幅% | 成交量(手)\n");
        int dailyLimit = Math.min(daily.size(), 30);
        for (int i = daily.size() - dailyLimit; i < daily.size(); i++) {
            KlineDaily k = daily.get(i);
            sb.append(k.getTradeDate()).append(" | ").append(k.getOpen()).append(" | ")
                    .append(k.getHigh()).append(" | ").append(k.getLow()).append(" | ")
                    .append(k.getClose()).append(" | ")
                    .append(k.getChangePct() == null ? "-" : k.getChangePct()).append(" | ")
                    .append(k.getVolume()).append("\n");
        }
        sb.append("\n");

        if (!weekly.isEmpty()) {
            sb.append("### 周线 (最近").append(Math.min(weekly.size(), 12)).append("周)\n");
            int weeklyLimit = Math.min(weekly.size(), 12);
            for (int i = weekly.size() - weeklyLimit; i < weekly.size(); i++) {
                KlineWeekly k = weekly.get(i);
                sb.append(k.getTradeDate()).append(" 开:").append(k.getOpen())
                        .append(" 收:").append(k.getClose())
                        .append(" 涨跌幅:").append(k.getChangePct() == null ? "-" : k.getChangePct()).append("%\n");
            }
            sb.append("\n");
        }

        if (!monthly.isEmpty()) {
            sb.append("### 月线 (最近").append(Math.min(monthly.size(), 6)).append("月)\n");
            int monthlyLimit = Math.min(monthly.size(), 6);
            for (int i = monthly.size() - monthlyLimit; i < monthly.size(); i++) {
                KlineMonthly k = monthly.get(i);
                sb.append(k.getTradeDate()).append(" 开:").append(k.getOpen())
                        .append(" 收:").append(k.getClose())
                        .append(" 涨跌幅:").append(k.getChangePct() == null ? "-" : k.getChangePct()).append("%\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    /**
     * 多级别技术指标 (日线+周线+月线)
     */
    public String buildMultiTimeframeIndicators(String code, int days) {
        String daily = buildIndicatorSummary(code, days);
        if (daily == null) return null;

        List<KlineWeekly> weekly = weeklyRepo.findRecentByCode(code, 30);
        List<KlineMonthly> monthly = monthlyRepo.findRecentByCode(code, 12);

        StringBuilder sb = new StringBuilder();
        sb.append(daily);
        if (!weekly.isEmpty()) {
            List<KlineDaily> weeklyAsDaily = new ArrayList<>();
            weekly.forEach(w -> {
                KlineDaily k = new KlineDaily();
                k.setTradeDate(w.getTradeDate());
                k.setOpen(w.getOpen());
                k.setHigh(w.getHigh());
                k.setLow(w.getLow());
                k.setClose(w.getClose());
                k.setVolume(w.getVolume());
                weeklyAsDaily.add(k);
            });
            sb.append(TechnicalIndicators.summarize("周线级别指标", weeklyAsDaily));
        }
        if (!monthly.isEmpty()) {
            List<KlineDaily> monthlyAsDaily = new ArrayList<>();
            monthly.forEach(m -> {
                KlineDaily k = new KlineDaily();
                k.setTradeDate(m.getTradeDate());
                k.setOpen(m.getOpen());
                k.setHigh(m.getHigh());
                k.setLow(m.getLow());
                k.setClose(m.getClose());
                k.setVolume(m.getVolume());
                monthlyAsDaily.add(k);
            });
            sb.append(TechnicalIndicators.summarize("月线级别指标", monthlyAsDaily));
        }
        return sb.toString();
    }

    /**
     * 日线技术指标摘要 (MA/MACD/RSI/KDJ/BOLL/量能)
     */
    public String buildIndicatorSummary(String code, int days) {
        List<KlineDaily> klines = sortedAsc(dailyRepo.findRecentByCode(code, days));
        if (klines.isEmpty()) {
            log.warn("No daily kline for indicator summary: {}", code);
            return null;
        }
        return TechnicalIndicators.summarize("日线级别指标 (" + code + ")", klines);
    }

    /**
     * 量价关系上下文 (均量比 / 量价背离特征)
     */
    public String buildVolumePriceContext(String code, int days) {
        List<KlineDaily> klines = sortedAsc(dailyRepo.findRecentByCode(code, Math.max(days, 30)));
        if (klines.size() < 10) return null;

        StringBuilder sb = new StringBuilder("=== 量价关系 (近").append(Math.min(klines.size(), 10)).append("个交易日) ===\n");

        int window = Math.min(klines.size(), 10);
        for (int i = klines.size() - window; i < klines.size(); i++) {
            KlineDaily k = klines.get(i);
            String pattern = volumePricePattern(klines, i);
            sb.append(k.getTradeDate()).append(" 收盘 ").append(k.getClose())
                    .append(" 涨跌幅 ").append(k.getChangePct() == null ? "-" : k.getChangePct()).append("%")
                    .append(" 成交量 ").append(k.getVolume())
                    .append(pattern.isEmpty() ? "" : " | " + pattern).append("\n");
        }

        // 统计: 近5日 vs 前20日 均量
        if (klines.size() >= 20) {
            List<BigDecimal> volumes = klines.stream()
                    .map(k -> BigDecimal.valueOf(k.getVolume() == null ? 0 : k.getVolume())).toList();
            BigDecimal vol5 = avg(volumes.subList(volumes.size() - 5, volumes.size()));
            BigDecimal vol20 = avg(volumes.subList(volumes.size() - 20, volumes.size()));
            if (vol20.signum() > 0) {
                double ratio = vol5.divide(vol20, 4, RoundingMode.HALF_UP).doubleValue();
                sb.append("\n近5日均量/前20日均量 = ").append(ratio);
                if (ratio >= 1.5) sb.append(" — 明显放量，关注方向选择");
                else if (ratio <= 0.7) sb.append(" — 明显缩量，观望情绪浓");
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    // ===== 内部工具 =====

    /** 单日量价特征 (放量上涨/缩量下跌等) */
    private static String volumePricePattern(List<KlineDaily> klines, int index) {
        if (index < 1) return "";
        KlineDaily cur = klines.get(index);
        KlineDaily prev = klines.get(index - 1);
        if (cur.getVolume() == null || prev.getVolume() == null || prev.getVolume() == 0) return "";
        double volRatio = (double) cur.getVolume() / prev.getVolume();
        boolean up = cur.getChangePct() != null && cur.getChangePct().signum() > 0;
        if (volRatio >= 1.5 && up) return "放量上涨";
        if (volRatio >= 1.5) return "放量下跌";
        if (volRatio <= 0.7 && up) return "缩量上涨";
        if (volRatio <= 0.7) return "缩量下跌";
        return "";
    }

    private static BigDecimal avg(List<BigDecimal> values) {
        if (values == null || values.isEmpty()) return BigDecimal.ZERO;
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal v : values) sum = sum.add(v);
        return sum.divide(BigDecimal.valueOf(values.size()), 4, RoundingMode.HALF_UP);
    }

    private static List<KlineDaily> sortedAsc(List<KlineDaily> klines) {
        List<KlineDaily> out = new ArrayList<>(klines);
        out.sort(Comparator.comparing(KlineDaily::getTradeDate));
        return out;
    }
}
