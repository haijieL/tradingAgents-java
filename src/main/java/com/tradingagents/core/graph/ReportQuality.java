package com.tradingagents.core.graph;

/**
 * 结构化产出质量判定：研报正文必须非空白、带 Markdown 标题、且非英文思考旁白。
 * 旁白启发式=前 60 个非空白字符中 ASCII 字母占比超过 80%——报告输出格式全是中文标题，
 * 英文开头基本为旁白；占比阈值避免误杀「PE(TTM)为24.47…」这类以缩写开头的正常正文。
 * 判定口径宁可漏判（旁白透传）不可错杀（合格报告被降级多烧一次模型调用）。
 */
final class ReportQuality {

    private ReportQuality() {}

    /** 判定文本可作为研报正文写回 state 键 */
    static boolean isAcceptable(String report) {
        return rejectReason(report) == null;
    }

    /** 不合格原因：null=合格；blank=空文本 / no-markdown-heading=无标题碎片 / english-aside=英文旁白 */
    static String rejectReason(String report) {
        if (report == null || report.isBlank()) {
            return "blank";
        }
        if (!report.contains("##")) {
            return "no-markdown-heading";
        }
        if (isEnglishAside(report)) {
            return "english-aside";
        }
        return null;
    }

    private static boolean isEnglishAside(String text) {
        int letters = 0;
        int total = 0;
        for (int i = 0; i < text.length() && total < 60; i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            total++;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                letters++;
            }
        }
        return total > 0 && letters * 100 > total * 80;
    }
}
