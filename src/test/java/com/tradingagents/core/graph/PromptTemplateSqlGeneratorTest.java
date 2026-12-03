package com.tradingagents.core.graph;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 开发期生成器（非断言测试）：把 B1PromptTemplateFixtures 的模板文本生成
 * db/11-prompt-templates.sql 种子（dollar-quoted），模板内容与测试常量零手抄漂移。
 * 改模板后重跑本测试刷新 SQL。生成后需手工 psql 应用。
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

    @Test
    void generateSeedSql() throws IOException {
        StringBuilder sql = new StringBuilder();
        sql.append("-- B1 prompt 模板化：pipeline_node.user_prompt_template 种子\n");
        sql.append("-- 模板内容由 PromptTemplateSqlGeneratorTest 从 B1PromptTemplateFixtures 程序化生成\n");
        sql.append("-- （fixtures 与 PromptTemplatesRegressionTest 的字节级回归绑定，勿手工编辑本文件的模板正文；\n");
        sql.append("--   改模板走 fixtures + 重跑生成器，或运行期 PUT /api/pipeline/{id} 热更新）\n");
        sql.append("-- 尚无对应节点的 contextType 模板（DEBATE/CIO）见 B1PromptTemplateFixtures，新增节点时取用\n\n");
        sql.append("ALTER TABLE pipeline_node ADD COLUMN IF NOT EXISTS user_prompt_template TEXT;\n");
        sql.append("COMMENT ON COLUMN pipeline_node.user_prompt_template IS '用户提示词模板（B1）：{{state_key}} 占位符，SaaStTemplateRenderer {{ }} 定界符渲染；派生键 debate_history_text/nl/research_decision_or_empty/trade_decision_or_empty；空=节点无法执行';\n\n");
        for (Map.Entry<String, String> e : NODE_TEMPLATE.entrySet()) {
            sql.append("UPDATE pipeline_node SET user_prompt_template = $tpl$").append(e.getValue())
                    .append("$tpl$ WHERE node_key = '").append(e.getKey()).append("';\n\n");
        }
        Path target = Path.of("src/main/resources/db/11-prompt-templates.sql");
        Files.writeString(target, sql.toString(), StandardCharsets.UTF_8);
        System.out.println("written: " + target.toAbsolutePath());
    }
}
