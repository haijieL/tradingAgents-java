package com.tradingagents.tools.support;

import com.tradingagents.data.dto.KlineRecord;
import com.tradingagents.data.provider.TencentDataProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 大盘/资金类工具共用的交易日解析：19 点 cutoff 回退 + 上证近段日线中找最近交易日。
 * 上证日线数据源=腾讯。
 */
@Component
public class TradingDayResolver {

    private final TencentDataProvider tencentProvider;

    public TradingDayResolver(TencentDataProvider tencentProvider) {
        this.tencentProvider = tencentProvider;
    }

    public record Resolution(LocalDate requested, LocalDate effective, String display) {
    }

    public Resolution resolve(String tradeDate) {
        LocalDate requested = LocalDate.parse(tradeDate.split(" ")[0].trim());
        LocalDate candidate = TradingDays.applyStableDataCutoff(requested, LocalDate.now(),
                LocalDateTime.now().getHour());
        LocalDate effective = candidate;
        try {
            List<KlineRecord> bars = tencentProvider.fetchKlineDataBySecid("sh000001", 12, 101);
            List<LocalDate> dates = bars.stream()
                    .sorted(Comparator.comparing(KlineRecord::tradeDate).reversed())
                    .map(KlineRecord::tradeDate)
                    .toList();
            Optional<LocalDate> recent = TradingDays.mostRecentTradingDay(candidate, dates);
            if (recent.isPresent()) {
                effective = recent.get();
            }
        } catch (Exception e) {
            // 日历拉取失败时退回候选日期，不阻断工具
        }
        return new Resolution(requested, effective, effective.toString());
    }

    /** 请求文本（ISO 日期） */
    public static String requestText(Resolution r) {
        return r.requested().toString();
    }

    /** 「已切换到最近交易日」说明行 */
    public static String rollbackLine(Resolution r) {
        return "说明: 输入日期 " + requestText(r) + " 无可用数据，已切换到最近交易日 " + r.display();
    }
}
