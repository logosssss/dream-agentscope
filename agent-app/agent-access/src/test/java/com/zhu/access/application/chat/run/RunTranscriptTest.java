package com.zhu.access.application.chat.run;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 一轮对话的正文草稿：增量攒着，结束帧整段替换，超长硬截断。
 */
class RunTranscriptTest {

    /** 只有增量时用草稿；来了结束帧就整段替换，后续增量不再收。 */
    @Test
    void finalFrameReplacesDraft() {
        RunTranscript transcript = new RunTranscript();
        transcript.appendDelta("原文");
        transcript.appendDelta("继续");
        assertThat(transcript.text()).isEqualTo("原文继续");

        transcript.replace("审核后的全文");
        transcript.appendDelta("迟到");
        assertThat(transcript.text()).isEqualTo("审核后的全文");
    }

    /** 一直没有正文时返回空串，不返回 null——落库列不能是 null。 */
    @Test
    void emptyWhenNothingArrived() {
        assertThat(new RunTranscript().text()).isEmpty();
    }

    /** 超长截断：草稿只留首屏，别把整篇留在内存里。 */
    @Test
    void capsDraftLength() {
        RunTranscript transcript = new RunTranscript();
        transcript.appendDelta("a".repeat(RunTranscript.MAX_CHARS - 1));
        transcript.appendDelta("b".repeat(100));
        assertThat(transcript.text()).hasSize(RunTranscript.MAX_CHARS);
    }

    /** 空增量与 null 不占位。 */
    @Test
    void ignoresEmptyDeltas() {
        RunTranscript transcript = new RunTranscript();
        transcript.appendDelta(null);
        transcript.appendDelta("");
        assertThat(transcript.text()).isEmpty();
    }
}
