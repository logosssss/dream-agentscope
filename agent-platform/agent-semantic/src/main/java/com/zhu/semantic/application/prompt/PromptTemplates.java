package com.zhu.semantic.application.prompt;

import java.util.Map;

/**
 * 提示词模板的文本规则：不允许空白；支持 {{变量}}，但变量必须有默认值或由调用方提供，
 * 渲染后不能残留任何 {{ / }} 痕迹。运行时兜底判断与管理端 Prompt 状态校验共用同一份规则。
 */
public final class PromptTemplates {

    private PromptTemplates() {
    }

    /** 校验一条不含变量的提示词模板。 @return 合法 null；不合法 {@code blank} / {@code placeholder} */
    public static String invalidReason(String template) {
        return invalidReason(template, Map.of());
    }

    /**
     * 校验一条可用 variables 渲染的提示词模板。
     *
     * @param template  原始模板
     * @param variables 可用变量值（调用方变量 + 来源默认值）
     * @return 合法返回 null；不合法返回原因码 {@code blank} / {@code placeholder}
     */
    public static String invalidReason(String template, Map<String, String> variables) {
        if (template == null || template.isBlank()) {
            return "blank";
        }
        if (hasPlaceholder(render(template, variables))) {
            return "placeholder";
        }
        return null;
    }

    /**
     * 只替换调用方给出的变量（写法 {{name}}）；未提供的变量原样保留，由校验判定是否残留。
     * 变量值按字面量替换，不递归展开；值为 null 当空串。
     */
    public static String render(String template, Map<String, String> variables) {
        if (template == null || variables == null || variables.isEmpty()) {
            return template;
        }
        String rendered = template;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                continue;
            }
            String value = entry.getValue() == null ? "" : entry.getValue();
            rendered = rendered.replace("{{" + entry.getKey() + "}}", value);
        }
        return rendered;
    }

    /**
     * 是否出现 {{ 或 }}（含未替换/未闭合的占位符）。渲染后仍有这种片段视为不合法，
     * 避免把原文里的 {{name}} 直接交给模型。
     */
    public static boolean hasPlaceholder(String text) {
        return text != null && (text.contains("{{") || text.contains("}}"));
    }
}
