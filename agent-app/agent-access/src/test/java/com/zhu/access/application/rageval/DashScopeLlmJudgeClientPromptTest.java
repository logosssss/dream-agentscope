package com.zhu.access.application.rageval;

import com.zhu.semantic.api.prompt.PromptService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 评测裁判提示词的来源：优先 Nacos 的 prompt.eval.judge.system，取不到/不合法时用类内兜底。
 */
class DashScopeLlmJudgeClientPromptTest {

    @Test
    void usesPromptServiceForJudgeSystemPrompt() {
        PromptService nacos = (key, variables, fallback) -> {
            assertThat(key).isEqualTo("prompt.eval.judge.system");
            assertThat(variables).isEmpty();
            return "Nacos 裁判提示词";
        };
        DashScopeLlmJudgeClient client = new DashScopeLlmJudgeClient("", nacos);

        assertThat(client.systemPrompt()).isEqualTo("Nacos 裁判提示词");
    }

    @Test
    void fallsBackToCodePromptWhenPromptServiceReturnsFallbackOrIsMissing() {
        PromptService fallback = (key, variables, codeFallback) -> {
            assertThat(codeFallback).isEqualTo(DashScopeLlmJudgeClient.SYSTEM);
            return codeFallback;
        };
        DashScopeLlmJudgeClient client = new DashScopeLlmJudgeClient("", fallback);
        assertThat(client.systemPrompt()).isEqualTo(DashScopeLlmJudgeClient.SYSTEM);

        DashScopeLlmJudgeClient noService = new DashScopeLlmJudgeClient("", null);
        assertThat(noService.systemPrompt()).isEqualTo(DashScopeLlmJudgeClient.SYSTEM);
        assertThat(DashScopeLlmJudgeClient.SYSTEM).isNotBlank().doesNotContain("{{");
    }
}
