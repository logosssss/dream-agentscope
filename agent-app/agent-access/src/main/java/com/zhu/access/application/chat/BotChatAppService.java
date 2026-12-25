package com.zhu.access.application.chat;

import com.zhu.access.application.chat.message.ChatMessageStore;
import com.zhu.access.application.chat.run.ConcurrentRunGuard;
import com.zhu.access.application.chat.run.RunLog;
import com.zhu.access.application.chat.run.RunStep;
import com.zhu.access.application.chat.session.SessionIndex;
import com.zhu.access.application.chat.session.SessionOwnerGate;
import com.zhu.access.application.account.QuotaGuard;
import com.zhu.access.domain.channel.AccessChannel;
import com.zhu.access.infrastructure.security.ClientIp;
import com.zhu.ops.tenant.TenantGate;
import com.zhu.ops.tenant.TenantUserGate;
import com.zhu.runtime.api.agent.AgentExecutor;
import com.zhu.runtime.api.agent.AgentRequest;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.semantic.api.prompt.PromptService;
import com.zhu.semantic.contract.product.ProductSemanticProvider;
import java.util.List;
import java.util.logging.Logger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * Bot 内部入口执行服务：tenant/user 由绑定解析后显式传入，不走登录会话线程；
 * 护栏、额度、用量、运行记录归触发者，群聊的运行时/会话/记忆命名空间归群级 principal。
 * 执行走 ChannelGateway.streamApi。
 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class BotChatAppService {

    private static final Logger log = Logger.getLogger(BotChatAppService.class.getName());

    private final AgentExecutor gateway;
    private final PromptService prompts;
    private final ProductSemanticProvider semantics;
    private final QuotaGuard quota;
    private final ConcurrentRunGuard concurrent;
    private final SessionIndex sessions;
    private final RunLog runs;
    private final TenantGate tenants;
    private final TenantUserGate tenantUsers;
    private final SessionOwnerGate owners;
    private final ChatMessageStore messages;

    public BotChatAppService(
            AgentExecutor gateway,
            PromptService prompts,
            ProductSemanticProvider semantics,
            QuotaGuard quota,
            ConcurrentRunGuard concurrent,
            SessionIndex sessions,
            RunLog runs,
            TenantGate tenants,
            TenantUserGate tenantUsers,
            SessionOwnerGate owners,
            ChatMessageStore messages) {
        this.gateway = gateway;
        this.prompts = prompts;
        this.semantics = semantics;
        this.quota = quota;
        this.concurrent = concurrent;
        this.sessions = sessions;
        this.runs = runs;
        this.tenants = tenants;
        this.tenantUsers = tenantUsers;
        this.owners = owners;
        this.messages = messages;
    }

    /** 单聊一轮流式对话：触发者与运行主体相同。 */
    public Flux<AgentStreamEvent> stream(String tenantId, String userId, String sessionId, String text) {
        return streamScoped(tenantId, userId, userId, sessionId, text);
    }

    /**
     * 群聊一轮流式对话：触发者 actorUserId 过租户用户闸、额度与归因；
     * groupPrincipalId 作为运行时 userId（会话/消息/记忆隔离在群命名空间），不碰任何人的个人记忆。
     */
    public Flux<AgentStreamEvent> streamGroup(
            String tenantId, String actorUserId, String groupPrincipalId, String sessionId, String text) {
        if (groupPrincipalId == null || groupPrincipalId.isBlank()) {
            throw new IllegalArgumentException("groupPrincipalId is required");
        }
        return streamScoped(tenantId, actorUserId, groupPrincipalId, sessionId, text);
    }

    private Flux<AgentStreamEvent> streamScoped(
            String tenantId, String actorUserId, String scopeUserId, String sessionId, String text) {
        String clientIp = ClientIp.capture();
        String prompt = AccessCaller.systemPrompt(prompts, semantics);
        AgentRequest agentRequest = new AgentRequest(
                null, tenantId, actorUserId, sessionId, prompt, text, scopeUserId);
        String agentId = sessionAgentId(agentRequest);
        Runnable remember = () -> sessions.record(
                tenantId, scopeUserId, sessionId, agentId, AccessChannel.IM.name(), text);
        ChatTurn.Recorder recorder = (status, runId, output, errorCode, requestId, started, steps) -> {
            if (actorUserId.equals(scopeUserId)) {
                SessionTurn.finish(
                        log, runs, sessions, messages, agentRequest, agentId, "API",
                        status, runId, requestId, clientIp, text, output, errorCode, steps,
                        started, null);
            } else {
                SessionTurn.finishScoped(
                        log, runs, sessions, messages, agentRequest, scopeUserId, agentId, "API",
                        status, runId, requestId, clientIp, text, output, errorCode, steps,
                        started, null);
            }
        };
        return GatedChat.stream(
                tenants,
                tenantUsers,
                owners,
                quota,
                concurrent,
                agentRequest,
                remember,
                () -> gateway.streamApi(agentRequest),
                recorder);
    }

    private String sessionAgentId(AgentRequest request) {
        String agentId = request.agentId();
        return agentId == null || agentId.isBlank() ? semantics.agentId() : agentId;
    }
}
