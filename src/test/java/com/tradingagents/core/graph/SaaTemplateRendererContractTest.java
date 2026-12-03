package com.tradingagents.core.graph;

import com.alibaba.cloud.ai.graph.agent.renderer.SaaStTemplateRenderer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.template.TemplateRenderer;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * B1 前置实证：SaaStTemplateRenderer（{{ }} 定界符 + THROW）对模板创作至关重要
 * 的行为事实——null 渲染、if() 条件、表达式独占行的换行处理、中文/JSON 字面量透传。
 * 模板种子与回归测试都建立在这些事实上。注意：ST4 的 `null=` 选项在本校验器下
 * 会把关键字 "null" 误判为必需变量（见 nullOptionOptionIsBrokenByValidator），
 * 模板一律不用它，空缺兜底交给 if() 条件。
 */
class SaaTemplateRendererContractTest {

    static final TemplateRenderer R = SaaStTemplateRenderer.builder()
            .startDelimiter("{{").endDelimiter("}}")
            .build();

    static Map<String, Object> vars(Object... kv) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static String esc(String s) {
        return s.replace("\n", "\\n");
    }

    @Test
    void plainVariableSubstitution() {
        assertThat(R.apply("股票：{{stock_name}}（{{stock_code}}）",
                vars("stock_name", "贵州茅台", "stock_code", "600519")))
                .isEqualTo("股票：贵州茅台（600519）");
    }

    @Test
    void nullVariableRendersEmpty_andSatisfiesValidation() {
        // key 必须存在（THROW 校验按 keySet 判定），value=null 渲染为空
        assertThat(R.apply("A{{k}}B", vars("k", null))).isEqualTo("AB");
    }

    @Test
    void missingVariableThrowsInThrowMode() {
        assertThatThrownBy(() -> R.apply("A{{missing}}B", vars("k", "v")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing");
    }

    @Test
    void ifConditionOnNullSkipsSection_andOnValueRendersIt() {
        assertThat(R.apply("A{{if(x)}}SECTION{{endif}}B", vars("x", null))).isEqualTo("AB");
        assertThat(R.apply("A{{if(x)}}SECTION{{endif}}B", vars("x", "v"))).isEqualTo("ASECTIONB");
        // "" 是真值（ST4 只把 null/空集合当假）——所以可选键统一用 null 占位而非 ""
        assertThat(R.apply("A{{if(x)}}SECTION{{endif}}B", vars("x", ""))).isEqualTo("ASECTIONB");
    }

    @Test
    void nullOptionOptionIsBrokenByValidator() {
        // ST4 的 null 默认值选项会被 getInputVariables 把关键字 "null" 当成必需变量 → THROW。
        // 这是模板创作的硬约束：不用 null= 选项。
        assertThatThrownBy(() -> R.apply("{{x; null=\"（无）\"}}", vars("x", "v")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("null");
    }

    @Test
    void literalJsonAndChineseBracesPassThrough() {
        String template = "输出格式 {\"key\": \"value\"}，花括号 {单} 保持原样 {{k}}";
        assertThat(R.apply(template, vars("k", "V")))
                .isEqualTo("输出格式 {\"key\": \"value\"}，花括号 {单} 保持原样 V");
    }

    @Test
    void newlineSuppressionRules() {
        // ST4 精确规则（原始字节级实证）：
        // 1) if 标签位于行首（行内无任何前置内容）时，吞掉其后紧跟的第一个换行
        // 2) if 前有其它内容（文本/表达式/endif）时不吞
        // 3) 存活下来的换行一律以「平台行分隔符」输出（AutoIndentWriter 取 line.separator，
        //    Windows 为 \r\n）——这正是 PromptTemplates.render 做归一化的原因；
        //    因此本契约用 lineSeparator 断言原始行为
        String ls = System.lineSeparator();
        assertThat(R.apply("{{if(x)}}SECTION{{endif}}T", vars("x", "v"))).isEqualTo("SECTIONT");
        assertThat(R.apply("{{if(x)}}\nSECTION{{endif}}T", vars("x", "v"))).isEqualTo("SECTIONT");
        assertThat(R.apply("{{if(x)}}\n\nSECTION{{endif}}T", vars("x", "v"))).isEqualTo(ls + "SECTIONT");
        assertThat(R.apply("{{if(x)}}\n\nSECTION{{endif}}T", vars("x", null))).isEqualTo("T");
        assertThat(R.apply("A{{if(x)}}\n\nSECTION{{endif}}T", vars("x", "v"))).isEqualTo("A" + ls + ls + "SECTIONT");
        assertThat(R.apply("T\n{{x}}\nU", vars("x", "V"))).isEqualTo("T" + ls + "V" + ls + "U");
    }
}
