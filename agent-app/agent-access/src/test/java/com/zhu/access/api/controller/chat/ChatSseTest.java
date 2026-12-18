package com.zhu.access.api.controller.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * SSE 帧包装：序号从 1 顺序递增，事件名跟着 type 走，正文原样透传。
 */
class ChatSseTest {

    /** 一帧一个号，从 1 开始，不跳号。 */
    @Test
    void numbersFramesFromOne() {
        List<ServerSentEvent<AgentStreamEvent>> frames = ChatSse.of(Flux.just(
                new AgentStreamEvent(AgentStreamEvent.TEXT_BLOCK_DELTA, "你"),
                new AgentStreamEvent(AgentStreamEvent.AGENT_RESULT, "你好")))
                .collectList()
                .block();

        assertThat(frames).isNotNull();
        assertThat(frames).hasSize(2);
        assertThat(frames.get(0).id()).isEqualTo("1");
        assertThat(frames.get(1).id()).isEqualTo("2");
    }

    /** 事件名与 data 都保留，前端既能按 data.type 也能按帧名分流。 */
    @Test
    void keepsEventNameAndPayload() {
        List<ServerSentEvent<AgentStreamEvent>> frames = ChatSse.of(
                        Flux.just(new AgentStreamEvent(AgentStreamEvent.ERROR, "UNAVAILABLE")))
                .collectList()
                .block();

        assertThat(frames).isNotNull();
        ServerSentEvent<AgentStreamEvent> frame = frames.get(0);
        assertThat(frame.event()).isEqualTo(AgentStreamEvent.ERROR);
        assertThat(frame.data()).isNotNull();
        assertThat(frame.data().text()).isEqualTo("UNAVAILABLE");
    }

    /** 空流不产生帧。 */
    @Test
    void emptyStreamHasNoFrames() {
        assertThat(ChatSse.of(Flux.empty()).collectList().block()).isEmpty();
    }
}
