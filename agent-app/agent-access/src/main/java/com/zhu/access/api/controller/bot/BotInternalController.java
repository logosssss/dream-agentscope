package com.zhu.access.api.controller.bot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.access.api.controller.chat.ChatSse;
import com.zhu.access.application.bot.BotChatRequest;
import com.zhu.access.application.bot.BotInboundService;
import com.zhu.access.application.bot.BotRegistryEntry;
import com.zhu.access.application.bot.BotSignatureService;
import com.zhu.access.application.bot.BotBindService;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * 适配器 → 用户进程内部 bot 入口。现有 CallerTokenFilter 仍先校验 X-Caller-Token；
 * 本入口再校验 bot_registry + Bot HMAC 签名。
 */
@RestController
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class BotInternalController {

    private final ObjectMapper json;
    private final BotBindService bindings;
    private final BotSignatureService signatures;
    private final BotInboundService inbound;

    public BotInternalController(
            ObjectMapper json,
            BotBindService bindings,
            BotSignatureService signatures,
            BotInboundService inbound) {
        this.json = json;
        this.bindings = bindings;
        this.signatures = signatures;
        this.inbound = inbound;
    }

    @PostMapping(value = "/api/internal/bot/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<AgentStreamEvent>> stream(
            @RequestBody String rawBody,
            @RequestHeader(value = BotSignatureService.HEADER_TIMESTAMP, required = false) String timestamp,
            @RequestHeader(value = BotSignatureService.HEADER_NONCE, required = false) String nonce,
            @RequestHeader(value = BotSignatureService.HEADER_SIGNATURE, required = false) String signature) {
        try {
            BotChatRequest request;
            try {
                request = json.readValue(rawBody, BotChatRequest.class);
            } catch (Exception error) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "bot chat body is invalid");
            }
            if (request == null || request.botId() == null || request.channel() == null
                    || request.botId().isBlank() || request.channel().isBlank()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "botId and channel are required");
            }
            BotRegistryEntry bot = bindings.findEnabledBot(request.botId().trim(), request.channel().trim())
                    .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "bot is not available"));
            if (!signatures.verify(bot, timestamp, nonce, signature, rawBody)) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED, "invalid bot signature");
            }
            return ChatSse.of(inbound.handle(bot, request));
        } catch (BusinessException error) {
            // SSE 接口在异常走 @RestControllerAdvice 时会因 Accept: text/event-stream 变成 500/406；
            // 统一改成流内 error 事件，Koishi 插件会记录为 AGENT_<错误码>，便于排障。
            return ChatSse.of(Flux.just(new AgentStreamEvent(
                    AgentStreamEvent.ERROR, error.errorCode().name())));
        }
    }
}
