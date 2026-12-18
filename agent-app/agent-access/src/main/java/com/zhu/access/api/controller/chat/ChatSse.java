package com.zhu.access.api.controller.chat;

import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/**
 * 把运行层事件包成 SSE 帧：每帧带一个从 1 开始单调递增的 id。
 *
 * <p>为什么要 id：同一条流里，正文可能先以增量出现、再以结束帧整段覆盖（普通档），危机档还会穿插
 * {@code generating}。客户端拿到乱序重发的帧时没有依据判断「这一帧是不是又给了一遍」；有了 id，
 * 至少能做三件事——丢重复（id 不大于已处理的）、发现缺口（id 跳号）、在日志里对齐前后端。
 *
 * <p>**不是**断点续传：续传要求服务端按 runId 留一段重放缓冲，并接受 {@code Last-Event-ID} 回放，
 * 这部分还没做。id 先落地，续传实现时不用再改协议。
 */
public final class ChatSse {

    /** 事件序号从 1 开始：0 留给「还没收到任何帧」。 */
    public static final long FIRST_SEQ = 1L;

    private ChatSse() {
    }

    /** 两个通道（WEB 与 API）共用同一套包装，避免一个有序号一个没有。 */
    public static Flux<ServerSentEvent<AgentStreamEvent>> of(Flux<AgentStreamEvent> events) {
        AtomicLong seq = new AtomicLong(FIRST_SEQ - 1);
        return events.map(event -> ServerSentEvent.<AgentStreamEvent>builder()
                .id(Long.toString(seq.incrementAndGet()))
                .event(event.type())
                .data(event)
                .build());
    }
}
