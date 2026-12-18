package com.example.minimal;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.harness.agent.HarnessAgent;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * 一条流式对话入口。框架事件 → 两帧 SSE（text_block_delta / agent_result）。
 *
 * <p>Spring MVC（spring-boot-starter-web）直接返回 Flux&lt;ServerSentEvent&gt; 即可，
 * 不需要 WebFlux：ServerSentEvent 在 spring-web 里，Servlet 的响应适配由 Spring 处理。
 */
@RestController
public class SseController {

    private final HarnessAgent agent;

    public SseController(HarnessAgent agent) {
        this.agent = agent;
    }

    /** 请求体：只有一句用户输入，没有会话 id、没有鉴权。 */
    public record ChatRequest(String text) {
    }

    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<SseFrames.Frame>> stream(@RequestBody ChatRequest request) {
        String text = request == null || request.text() == null ? "" : request.text();
        Msg user = Msg.builder().role(MsgRole.USER).textContent(text).build();
        return agent.streamEvents(user)
                .map(SseFrames::from)
                .filter(frame -> frame != null)
                .map(frame -> ServerSentEvent.<SseFrames.Frame>builder()
                        .event(frame.type())
                        .data(frame)
                        .build());
    }
}
