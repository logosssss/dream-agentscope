package com.zhu.access.application.chat.run;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 运行摘要裁剪。锁定三件事：不再按 40 字裁、超长带省略号、换行压成空格。
 */
class RunSummariesTest {

    @Test
    void keepsTextWellBeyondTheOldFortyCharLimit() {
        String text = "记住了，常先生。名字已存入长期记忆，后续会自然带上这个称呼。有事随时可以问我，"
                + "比如帮你查一下这个月的账单、看看哪条工单还没处理，或者把一段投诉翻译成正式说法。";

        String clipped = RunSummaries.clip(text);

        assertThat(clipped.length()).isGreaterThan(60);
        assertThat(clipped).isEqualTo(text.strip());
    }

    @Test
    void truncatesAtTheLimitAndMarksIt() {
        String text = "字".repeat(RunSummaries.LIMIT + 50);

        String clipped = RunSummaries.clip(text);

        assertThat(clipped).hasSize(RunSummaries.LIMIT + 1);
        assertThat(clipped).endsWith("…");
        assertThat(clipped).startsWith("字");
    }

    @Test
    void keepsExactlyLimitCharsWithoutEllipsis() {
        String text = "a".repeat(RunSummaries.LIMIT);

        assertThat(RunSummaries.clip(text)).isEqualTo(text);
        assertThat(RunSummaries.clip(text)).doesNotEndWith("…");
    }

    @Test
    void flattensNewlinesAndHandlesEmpty() {
        assertThat(RunSummaries.clip("hello\nworld\r\n")).isEqualTo("hello world");
        assertThat(RunSummaries.clip(null)).isEmpty();
        assertThat(RunSummaries.clip("   ")).isEmpty();
    }
}
