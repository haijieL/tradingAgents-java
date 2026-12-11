package com.tradingagents.tools.news;

import com.tradingagents.tools.news.ChinaNewsTool.NewsItem;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChinaNewsToolTest {

    private static NewsItem news(String title, String content, String publishTime) {
        return new NewsItem(title, "", content,
                publishTime == null ? null : LocalDateTime.parse(publishTime), "东方财富", "", "", "");
    }

    @Test
    void companyAliasesStripsSuffixesAndAddsShortened() {
        assertThat(ChinaNewsTool.companyAliases("贵州茅台"))
                .containsExactly("贵州茅台", "茅台");

        // CN 对每个后缀独立 endswith 判定（不递归剥离）：
        // 「…股份有限公司」同时命中「股份有限公司」与「有限公司」两个后缀，产出两个剥壳别名
        List<String> aliases = ChinaNewsTool.companyAliases("宁德时代科技股份有限公司");
        assertThat(aliases).containsExactly(
                "宁德时代科技股份有限公司", "时代科技股份有限公司", "宁德时代科技股份", "宁德时代科技");
        assertThat(aliases).allMatch(a -> a.length() >= 2);

        assertThat(ChinaNewsTool.companyAliases("")).isEmpty();
        assertThat(ChinaNewsTool.companyAliases(null)).isEmpty();
    }

    @Test
    void relevanceScoreTitleSymbolHitIsCappedAt100() {
        NewsItem direct = news("600519 发布2026年度业绩报告", "贵州茅台发布年度业绩报告", "2026-12-10T10:00:00");
        int score = ChinaNewsTool.relevanceScore(direct, "600519", "贵州茅台",
                ChinaNewsTool.companyAliases("贵州茅台"));
        assertThat(score).isEqualTo(100); // 90+70+30+18 → clamp 100
    }

    @Test
    void relevanceScoreBodyOnlyHitStaysLow() {
        NewsItem bodyOnly = news("A股市场周报：本周市场回顾",
                "本周市场震荡，其中提到贵州茅台的季度业绩表现。", "2026-12-10T10:00:00");
        int score = ChinaNewsTool.relevanceScore(bodyOnly, "600519", "贵州茅台",
                ChinaNewsTool.companyAliases("贵州茅台"));
        // 标题 broad-context("市场") -35；正文别名 +20 + 事件词 +8；标题无别名无代码 -25
        assertThat(score).isLessThanOrEqualTo(20);
    }

    @Test
    void relevanceScoreZeroWhenNothingMatches() {
        NewsItem unrelated = news("国家统计局发布重磅数据", "资本市场今日无大事提醒。", "2026-12-10T10:00:00");
        int score = ChinaNewsTool.relevanceScore(unrelated, "600519", "贵州茅台",
                ChinaNewsTool.companyAliases("贵州茅台"));
        assertThat(score).isZero();
    }

    @Test
    void highConfidenceRequiresDirectTitleHit() {
        NewsItem direct = news("贵州茅台：关于回购股份的公告", "贵州茅台发布公告。", "2026-12-10T10:00:00");
        assertThat(ChinaNewsTool.isHighConfidence(direct, "600519", "贵州茅台")).isTrue();

        NewsItem enumerated = news("贵州茅台等多家白酒企业公布业绩", "多家公司公布业绩。", "2026-12-10T10:00:00");
        assertThat(ChinaNewsTool.isHighConfidence(enumerated, "600519", "贵州茅台")).isFalse();

        NewsItem bodyOnly = news("白酒板块走强", "其中贵州茅台上涨。", "2026-12-10T10:00:00");
        assertThat(ChinaNewsTool.isHighConfidence(bodyOnly, "600519", "贵州茅台")).isFalse();
    }

    @Test
    void rankNewsFiltersNonPositiveAndSortsByScore() {
        // 两条公司直指新闻都 clamp 到 100 分，按发布时间降序 → 新的在前
        NewsItem high = news("贵州茅台发布业绩公告", "贵州茅台公告。", "2026-12-09T10:00:00");
        NewsItem medium = news("贵州茅台签署合作协议", "公司协议内容。", "2026-12-08T10:00:00");
        NewsItem noise = news("下周市场策略展望", "市场一周回顾。", "2026-12-10T09:00:00");

        List<NewsItem> ranked = ChinaNewsTool.rankNews(List.of(noise, medium, high), "600519", "贵州茅台", 20);
        assertThat(ranked).hasSize(2).doesNotContain(noise);
        assertThat(ranked.get(0)).isEqualTo(high);
        assertThat(ranked.get(1)).isEqualTo(medium);
    }

    @Test
    void formatNewsSectionMatchesCnLayout() {
        NewsItem item = new NewsItem("贵州茅台发布业绩公告", "", "贵州茅台公告内容。",
                LocalDateTime.of(2026, 12, 10, 10, 0), "东方财富", "http://example.com/a", "", "");
        String section = ChinaNewsTool.formatNewsSection(List.of(item), "东方财富新闻（实时）", "已按窗口过滤");
        assertThat(section)
                .startsWith("## 东方财富新闻（实时）\n**说明**: 已按窗口过滤\n")
                .contains("- [**贵州茅台发布业绩公告**](http://example.com/a)")
                .contains("  - 时间: 2026-12-10 10:00 | 来源: 东方财富")
                .contains("  - 摘要: 贵州茅台公告内容。")
                .contains("  - 类别: 其他 | 情绪: 中性 | 重要性: 中");
    }

    @Test
    void normalizeSymbolAndStripRedundantTitle() {
        assertThat(ChinaNewsTool.normalizeAShareSymbol("600519.SH")).isEqualTo("600519");
        assertThat(ChinaNewsTool.normalizeAShareSymbol("000001.sz")).isEqualTo("000001");

        assertThat(ChinaNewsTool.stripRedundantTitle("贵州茅台公告", "贵州茅台公告的具体内容。"))
                .isEqualTo("的具体内容。");
        assertThat(ChinaNewsTool.stripRedundantTitle("标题", "正文不以标题开头"))
                .isEqualTo("正文不以标题开头");
    }

    @Test
    void nfkcNormalizationMatchesFullWidthText() {
        assertThat(ChinaNewsTool.textContainsCompanyName("贵州茅台（全角Ａ）公告", "贵州茅台")).isTrue();
        assertThat(ChinaNewsTool.findMatchingAliases("贵州茅台Ａ公告", List.of("贵州茅台A")))
                .containsExactly("贵州茅台A");
    }
}
