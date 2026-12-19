package com.zhu.bootstrap;

import com.zhu.access.application.rageval.DashScopeLlmJudgeClient;
import com.zhu.docs.api.DocsAskPrompt;
import com.zhu.product.rag.RagPrompt;
import com.zhu.semantic.api.prompt.PlatformPrompt;
import com.zhu.semantic.application.prompt.PromptTemplates;
import com.zhu.semantic.config.safety.ClasspathCrisisPrompt;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Nacos Prompt 纳管后的静态文本规则与 4 条代码兜底。不连接 Nacos。
 */
class PromptTemplatesTest {

    @Test
    void staticRulesRejectBlankAndAnyPlaceholderTrace() {
        assertThat(PromptTemplates.invalidReason("普通系统提示词")).isNull();
        assertThat(PromptTemplates.invalidReason(null)).isEqualTo("blank");
        assertThat(PromptTemplates.invalidReason("   ")).isEqualTo("blank");
        // 4 条系统提示词都不声明变量：完整的、未闭合的占位符都不合法。
        assertThat(PromptTemplates.invalidReason("你好 {{name}}")).isEqualTo("placeholder");
        assertThat(PromptTemplates.invalidReason("你好 {{name")).isEqualTo("placeholder");
        assertThat(PromptTemplates.invalidReason("你好 name}}")).isEqualTo("placeholder");
        // JSON 输出说明里的成对花括号不算占位符。
        assertThat(PromptTemplates.invalidReason("输出 {\"relevance\":0.0,\"reason\":\"...\"}")).isNull();
    }

    @Test
    void managedKeysAreTheFourNacosPromptsInOrder() {
        assertThat(PlatformPrompt.managedKeys()).containsExactly(
                "prompt.companion.system",
                "prompt.rag.system",
                "prompt.docs.system",
                "prompt.eval.judge.system");
        assertThat(PlatformPrompt.MANAGED).hasSize(4);
        assertThat(PlatformPrompt.MANAGED).allSatisfy(item -> {
            assertThat(item.name()).isNotBlank();
            assertThat(item.usage()).isNotBlank();
        });
        assertThat(PlatformPrompt.isManaged("prompt.companion.system")).isTrue();
        assertThat(PlatformPrompt.isManaged("prompt.safety.crisis")).isFalse();
        assertThat(PlatformPrompt.isManaged("prompt.platform.system")).isFalse();
    }

    /** 变量有默认值/调用方值时可渲染；缺少值或只残留半截占位符时判不合法。 */
    @Test
    void variablesRenderWithDefaultsAndCallerOverride() {
        String template = "示例：{{user_input}}，查询 {{query}}，参考 {{doc_id}}，摘要 {{summary}}";
        Map<String, String> defaults = Map.of(
                "user_input", "示例输入", "query", "示例查询", "doc_id", "DOC-001", "summary", "示例摘要");
        assertThat(PromptTemplates.invalidReason(template, defaults)).isNull();
        assertThat(PromptTemplates.render(template, defaults)).isEqualTo(
                "示例：示例输入，查询 示例查询，参考 DOC-001，摘要 示例摘要");
        // 调用方变量覆盖默认值（PromptAppService 合并 Map 时 putAll 覆盖）。
        assertThat(PromptTemplates.render("查询 {{query}}", Map.of("query", "真实问题"))).isEqualTo("查询 真实问题");
        // 缺任一变量默认值都判不合法，不把占位符原文交给模型。
        assertThat(PromptTemplates.invalidReason(template, Map.of("query", "只有查询"))).isEqualTo("placeholder");
        assertThat(PromptTemplates.invalidReason("你好 {{name", Map.of("name", "张三"))).isEqualTo("placeholder");
        // 默认值为空串也算提供了值（不残留占位符）；值按字面量替换、不递归展开。
        assertThat(PromptTemplates.invalidReason("前缀{{x}}", Map.of("x", ""))).isNull();
        assertThat(PromptTemplates.render("{{a}}", Map.of("a", "{{b}}"))).isEqualTo("{{b}}");
    }

    /** 4 条代码兜底必须可用、静态、无占位符；Nacos 不可用时它们就是线上兜底。 */
    @Test
    void fallbackTextsAreNonBlankAndStatic() {
        assertThat(PromptTemplates.invalidReason(PlatformPrompt.SYSTEM_FALLBACK)).isNull();
        assertThat(PromptTemplates.invalidReason(RagPrompt.SYSTEM)).isNull();
        assertThat(PromptTemplates.invalidReason(DocsAskPrompt.SYSTEM)).isNull();
        assertThat(PromptTemplates.invalidReason(DashScopeLlmJudgeClient.SYSTEM)).isNull();
        // 危机话术不进 Nacos，但同样不能把占位符痕迹交给模型。
        assertThat(PromptTemplates.invalidReason(new ClasspathCrisisPrompt().text())).isNull();
    }
}
