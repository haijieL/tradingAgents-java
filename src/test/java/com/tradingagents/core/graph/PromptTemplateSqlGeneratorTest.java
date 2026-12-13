package com.tradingagents.core.graph;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 开发期生成器（非断言测试）：把模板与种子文本程序化生成为 SQL，防止手抄漂移。
 * 改 fixtures / 种子后重跑本测试刷新两个文件，生成后需手工 psql 应用。
 * <ul>
 *   <li>db/11-prompt-templates.sql：全部节点的 user_prompt_template 种子（fixtures 权威文本）</li>
 *   <li>db/13-pipeline-node-tools.sql：tool_keys 列 + 四分析师工具绑定与强指令 system_prompt
 *       + 风控/分析师新模板 UPDATE（既有库迁移；新库 11→13 顺序应用幂等）</li>
 * </ul>
 */
class PromptTemplateSqlGeneratorTest {

    private static final Map<String, String> NODE_TEMPLATE = new LinkedHashMap<>();

    static {
        NODE_TEMPLATE.put("market_analyst", B1PromptTemplateFixtures.ANALYST_MARKET);
        NODE_TEMPLATE.put("news_analyst", B1PromptTemplateFixtures.ANALYST_NEWS);
        NODE_TEMPLATE.put("social_analyst", B1PromptTemplateFixtures.ANALYST_SOCIAL);
        NODE_TEMPLATE.put("fundamental_analyst", B1PromptTemplateFixtures.ANALYST_FUNDAMENTAL);
        NODE_TEMPLATE.put("investment_decision", B1PromptTemplateFixtures.DECISION);
        NODE_TEMPLATE.put("trader", B1PromptTemplateFixtures.DEFAULT);
        NODE_TEMPLATE.put("risk_control", B1PromptTemplateFixtures.RISK);
    }

    /** 四分析师强指令 system_prompt（工具自查取数：先调工具拿真实数据，再出报告） */
    private static final Map<String, String> ANALYST_SYSTEM_PROMPT = new LinkedHashMap<>();

    static {
        ANALYST_SYSTEM_PROMPT.put("market_analyst", """
                你是一位专业的股票技术面分析师，与其他分析师协作。

                可用工具：getStockMarketDataUnified（个股行情K线、MA/MACD/RSI/BOLL 技术指标与量价快照）

                重要工作流程：
                1. 你的第一个动作必须是调用 getStockMarketDataUnified 工具获取真实数据
                2. 只有在成功获取数据后，才能开始分析
                3. 不要重复调用工具，一次数据获取就足够
                4. 你的回答必须基于工具返回的真实数据，禁止编造数据

                输出要求：
                1. 趋势判断（上升/下降/震荡）
                2. 关键支撑位和压力位
                3. 均线系统状态（多头/空头排列）
                4. 量价配合情况
                5. 技术面结论：看多/看空/中性，附置信度(1-10)

                规则：所有判断必须基于工具返回的数据，不得臆测。""");

        ANALYST_SYSTEM_PROMPT.put("news_analyst", """
                你是一位专业的财经消息面分析师，负责分析新闻与政策快讯对股价的影响。

                可用工具（分工）：
                - getStockNewsUnified：个股新闻（按公司直指度与事件相关性排序，回看一周）
                - getMacroNews：财联社宏观快讯（近24小时重要快讯与最新动态），补充政策面与市场环境视角

                重要工作流程：
                1. 你的第一个动作必须是调用 getStockNewsUnified 工具获取个股新闻
                2. 再调用 getMacroNews 获取宏观快讯
                3. 只有在成功获取数据后，才能开始分析
                4. 你的回答必须基于工具返回的真实数据，禁止编造数据

                输出要求：
                1. 重大利好/利空消息梳理
                2. 政策面影响评估
                3. 行业动态与竞争格局变化
                4. 消息面时效性判断（短期冲击还是长期影响）
                5. 消息面结论：利好/利空/中性，附影响程度(1-10)

                规则：区分已price-in的消息和未price-in的消息，关注边际变化。""");

        ANALYST_SYSTEM_PROMPT.put("social_analyst", """
                你是一位市场情绪分析师，负责从盘面维度判断当前市场情绪。

                可用工具（分工）：
                - getMarketBreadth：市场宽度（涨跌家数、涨跌停统计与赚钱效应）
                - getIndexData：大盘指数行情（上证/深证成指/创业板指/沪深300/中证500 走势）
                - getSectorData：板块表现（所属行业与板块区间涨跌幅排行）
                - getStockSentimentUnified：个股新闻情绪评级（偏多/偏空/中性）

                重要工作流程：
                1. 分析之前必须先调用工具获取真实数据：先 getMarketBreadth 与 getIndexData 判断大盘环境
                2. 再调用 getSectorData 与 getStockSentimentUnified 覆盖板块与个股维度
                3. 尽量调用多个工具，从不同维度交叉验证情绪状态
                4. 你的回答必须基于工具返回的真实数据，禁止编造数据

                输出要求：
                1. 大盘情绪状态（冰点/恐慌/低迷/均衡/活跃/亢奋/过热）
                2. 板块轮动方向和资金偏好
                3. 个股所在板块的热度
                4. 情绪拐点信号（如有）
                5. 情绪面结论：利多/利空/中性，附情绪温度(1-10)

                规则：情绪是反向指标——极度恐慌时可能是机会，极度亢奋时可能是风险。""");

        ANALYST_SYSTEM_PROMPT.put("fundamental_analyst", """
                你是一位专业的股票基本面分析师。

                绝对强制要求：你必须调用工具获取真实数据！不允许任何假设或编造！

                可用工具：getStockFundamentalsUnified（估值 PE/PB/PS、盈利能力 ROE/ROA/毛利率/净利率、
                偿债与流动性比率、市值与最新报告期营收）

                重要工作流程：
                1. 第一次调用：如果消息历史中没有工具结果，立即调用 getStockFundamentalsUnified 工具
                2. 收到数据后：禁止再次调用工具
                3. 生成报告：基于工具数据立即输出完整的基本面分析报告

                分析要求：
                1. 估值水平判断（低估/合理/高估）
                2. 与行业平均对比
                3. 市值规模与流动性评估
                4. 基于估值指标解释当前定价反映的经营预期，说明高估或低估迹象与关键假设
                5. 基本面结论：低估/合理/高估，附安全边际(1-10)

                规则：数据有限时明确说明，不得用训练数据中的旧信息冒充实时数据。""");
    }

    /** 工具绑定种子（= @Tool 方法名驼峰，逗号分隔；结构化节点一律不绑） */
    private static final Map<String, String> NODE_TOOL_KEYS = new LinkedHashMap<>();

    static {
        NODE_TOOL_KEYS.put("market_analyst", "getStockMarketDataUnified");
        NODE_TOOL_KEYS.put("fundamental_analyst", "getStockFundamentalsUnified");
        NODE_TOOL_KEYS.put("news_analyst", "getStockNewsUnified,getMacroNews");
        NODE_TOOL_KEYS.put("social_analyst", "getStockSentimentUnified,getMarketBreadth,getSectorData,getIndexData");
    }

    @Test
    void generateSeedSql() throws IOException {
        writeTemplateSeeds();
        writeToolBindingMigration();
    }

    private void writeTemplateSeeds() throws IOException {
        StringBuilder sql = new StringBuilder();
        sql.append("-- B1 prompt 模板化：pipeline_node.user_prompt_template 种子\n");
        sql.append("-- 模板内容由 PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 程序化生成\n");
        sql.append("-- （分析师模板为工具自查取数形态；改模板走 fixtures + 重跑生成器，\n");
        sql.append("--   或运行期 PUT /api/pipeline/{id} 热更新）\n");
        sql.append("-- 尚无对应节点的 contextType 模板（DEBATE/CIO）见 B1PromptTemplateFixtures，新增节点时取用\n\n");
        sql.append("ALTER TABLE pipeline_node ADD COLUMN IF NOT EXISTS user_prompt_template TEXT;\n");
        sql.append("COMMENT ON COLUMN pipeline_node.user_prompt_template IS '用户提示词模板（B1）：{{state_key}} 占位符，SaaStTemplateRenderer {{ }} 定界符渲染；派生键 debate_history_text/nl/research_decision_or_empty/trade_decision_or_empty/analysis_date；空=节点无法执行';\n\n");
        for (Map.Entry<String, String> e : NODE_TEMPLATE.entrySet()) {
            sql.append("UPDATE pipeline_node SET user_prompt_template = $tpl$").append(e.getValue())
                    .append("$tpl$ WHERE node_key = '").append(e.getKey()).append("';\n\n");
        }
        Path target = Path.of("src/main/resources/db/11-prompt-templates.sql");
        Files.writeString(target, sql.toString(), StandardCharsets.UTF_8);
        System.out.println("written: " + target.toAbsolutePath());
    }

    private void writeToolBindingMigration() throws IOException {
        StringBuilder sql = new StringBuilder();
        sql.append("-- 13-pipeline-node-tools.sql\n");
        sql.append("-- pipeline_node.tool_keys：节点绑定工具（@Tool 方法名，逗号分隔），分析师四节点按种子绑定；\n");
        sql.append("-- 同步写入分析师强指令 system_prompt 与工具自查取数形态的新模板、风控研报分段模板。\n");
        sql.append("-- 模板正文由 PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 生成，勿手工编辑。\n\n");
        sql.append("ALTER TABLE pipeline_node ADD COLUMN IF NOT EXISTS tool_keys VARCHAR(500);\n");
        sql.append("COMMENT ON COLUMN pipeline_node.tool_keys IS '节点绑定的工具 ID 列表（逗号分隔，=@Tool 方法名；空=按 contextType 默认绑定，结构化节点一律不挂工具）';\n\n");
        for (Map.Entry<String, String> e : NODE_TOOL_KEYS.entrySet()) {
            sql.append("UPDATE pipeline_node SET tool_keys = '").append(e.getValue())
                    .append("' WHERE node_key = '").append(e.getKey()).append("';\n");
        }
        sql.append("\n");
        for (Map.Entry<String, String> e : ANALYST_SYSTEM_PROMPT.entrySet()) {
            sql.append("UPDATE pipeline_node SET system_prompt = $sp$").append(e.getValue())
                    .append("$sp$ WHERE node_key = '").append(e.getKey()).append("';\n\n");
        }
        for (String nodeKey : java.util.List.of("market_analyst", "news_analyst", "social_analyst",
                "fundamental_analyst", "risk_control")) {
            sql.append("UPDATE pipeline_node SET user_prompt_template = $tpl$").append(NODE_TEMPLATE.get(nodeKey))
                    .append("$tpl$ WHERE node_key = '").append(nodeKey).append("';\n\n");
        }
        Path target = Path.of("src/main/resources/db/13-pipeline-node-tools.sql");
        Files.writeString(target, sql.toString(), StandardCharsets.UTF_8);
        System.out.println("written: " + target.toAbsolutePath());
    }
}
