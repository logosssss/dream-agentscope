package com.zhu.access.api.controller.chat;

import com.zhu.access.api.dto.chat.ChatRequest;
import com.zhu.access.application.chat.ChatAppService;
import com.zhu.access.application.knowledge.RetrievalTraceRecorder;
import com.zhu.common.context.TenantContext;
import com.zhu.common.context.UserContext;
import com.zhu.common.dto.ApiResult;
import com.zhu.runtime.api.agent.AgentResponse;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * WEB 聊天入口。同步 JSON 和 SSE 都只做参数接入，执行交给 ChatAppService。
 * 显式 {@code channel=API} 会被拒绝；程序调用请走 {@link ApiAgentChatController}。
 */
@RestController
public class ChatController {

    private final ChatAppService chats;

    private final RetrievalTraceRecorder retrievalTraces;

    public ChatController(ChatAppService chats, RetrievalTraceRecorder retrievalTraces) {
        this.chats = chats;
        this.retrievalTraces = retrievalTraces;
    }

    /**
     * 执行一次对话。线程上下文由 AccessIdentityFilter 写入和清理，这里不再覆盖，避免空请求体冲掉请求头。
     */
    @PostMapping("/api/chat")
    public ApiResult<AgentResponse> chat(@RequestBody ChatRequest request) {
        return ApiResult.ok(chats.chat(request));
    }

    /**
     * 流式输出。返回 Flux，不在请求线程上等待模型。身份在 ChatAppService 里同步抄走。
     * 帧序号由 {@link ChatSse} 统一编，两个通道不各写一套。
     */
    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<AgentStreamEvent>> stream(@RequestBody ChatRequest request) {
        // 身份在请求线程抄走；落库只对 knowledge_retrieval 事件生效，其它事件原样透传。
        String tenantId = TenantContext.get();
        String userId = UserContext.get();
        return ChatSse.of(retrievalTraces.capture(chats.stream(request), tenantId, userId));
    }
}
