package com.tradingagents.core.graph;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 决策方向词表与归一：全链路唯一实现点（记忆存储、交易执行、文本兜底共用）。
 * 标准方向词 = 买入 / 卖出 / 持有 / 观望；别名覆盖模型可能输出的中英文变体，
 * 拉丁词忽略大小写。state 键 direction 与正文扫描的产出都须经本类归一后才算 canonical 值。
 */
public final class DecisionDirections {

    private DecisionDirections() {}

    /** 别名 → 标准方向词（标准词为恒等映射）；contains 匹配，靠前者优先 */
    private static final List<Map.Entry<String, String>> ALIASES = List.of(
            Map.entry("买入", "买入"), Map.entry("做多", "买入"), Map.entry("加仓", "买入"),
            Map.entry("卖出", "卖出"), Map.entry("做空", "卖出"), Map.entry("减持", "卖出"),
            Map.entry("持有", "持有"),
            Map.entry("观望", "观望"), Map.entry("空仓", "观望"), Map.entry("neutral", "观望"),
            Map.entry("buy", "买入"), Map.entry("sell", "卖出"),
            Map.entry("hold", "持有"), Map.entry("wait", "观望"));

    private static final Set<String> CANONICAL = Set.of("买入", "卖出", "持有", "观望");

    /** 方向值归一：命中别名表返回标准词，未命中原样返回（null/空白原样返回） */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String compact = raw.trim();
        if (compact.isEmpty()) {
            return compact;
        }
        String lower = compact.toLowerCase();
        for (Map.Entry<String, String> alias : ALIASES) {
            if (lower.contains(alias.getKey())) {
                return alias.getValue();
            }
        }
        return compact;
    }

    /** 方向值归一并兜底：归一结果不在标准词集合内（含 null/空白）返回「未知」 */
    public static String normalizeOrUnknown(String raw) {
        String normalized = normalize(raw);
        return normalized != null && CANONICAL.contains(normalized) ? normalized : "未知";
    }

    /**
     * 正文方向判定：所有方向词取文中首次出现位置最早者（与按固定词序扫描不同，
     * 「先观望后买入」的文本不会因买入排在前面而误判），无命中返回 null
     */
    public static String fromText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String lower = text.toLowerCase();
        int bestIndex = Integer.MAX_VALUE;
        String bestWord = null;
        for (Map.Entry<String, String> alias : ALIASES) {
            int index = lower.indexOf(alias.getKey());
            if (index >= 0 && index < bestIndex) {
                bestIndex = index;
                bestWord = alias.getValue();
            }
        }
        return bestWord;
    }

    /** 标准方向词 → 交易指令侧；其余值（含「未知」/null）返回 null */
    public static String toOrderSide(String canonical) {
        return switch (canonical == null ? "" : canonical) {
            case "买入" -> "BUY";
            case "卖出" -> "SELL";
            case "持有" -> "HOLD";
            case "观望" -> "WAIT";
            default -> null;
        };
    }
}
