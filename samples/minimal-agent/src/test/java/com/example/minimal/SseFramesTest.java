package com.example.minimal;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import org.junit.jupiter.api.Test;

/**
 * 只测事件映射：不启动 Spring、不调模型。
 *
 * <p>守的是两条契约：text_block_delta 是追加语义（片段原样给前端），
 * agent_result 是替换语义（整段给前端）；其它事件不推。
 */
class SseFramesTest {

    @Test
    void mapsDeltaAndFinalToTwoFrameKinds() {
        TextBlockDeltaEvent delta = new TextBlockDeltaEvent("msg-1", "block-1", "你");
        assertThat(SseFrames.from(delta)).isEqualTo(new SseFrames.Frame("text_block_delta", "你"));

        Msg full = Msg.builder().role(MsgRole.ASSISTANT).textContent("你好").build();
        assertThat(SseFrames.from(new AgentResultEvent(full)))
                .isEqualTo(new SseFrames.Frame("agent_result", "你好"));
    }

    @Test
    void ignoresEverythingElse() {
        assertThat(SseFrames.from(null)).isNull();
    }
}
