package com.zhu.bootstrap;

import com.zhu.access.api.dto.chat.ChatRequest;
import com.zhu.access.application.chat.message.AbsentChatMessageStore;
import com.zhu.access.application.chat.ChatAppService;
import com.zhu.access.application.chat.run.ConcurrentRunGuard;
import com.zhu.access.application.account.QuotaGuard;
import com.zhu.access.application.chat.run.RunLog;
import com.zhu.access.application.chat.run.RunStep;
import com.zhu.access.application.chat.session.SessionIndex;
import com.zhu.access.config.AccessLimitProperties;
import com.zhu.access.domain.channel.AccessChannel;
import com.zhu.common.context.RequestIdContext;
import com.zhu.common.context.TenantContext;
import com.zhu.common.context.UserContext;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.runtime.api.agent.AgentExecutor;
import com.zhu.runtime.api.agent.AgentRequest;
import com.zhu.runtime.api.agent.AgentResponse;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 运行记录只留短摘要和异常类型。写失败不改变回复。不连接 MySQL。
 */
class ChatRunTest {

    /** 对话会把用户留在线程上，结束时清掉。 */
    @AfterEach
    void clearIdentity() {
        TenantContext.clear();
        UserContext.clear();
        RequestIdContext.clear();
    }

    /** 请求号在入口抄进运行记录：报障时能按号查到这一轮。 */
    @Test
    void requestIdIsCopiedIntoRunRecord() {
        Captured captured = new Captured();
        AtomicReference<String> attached = new AtomicReference<>();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.execute(any())).thenReturn(new AgentResponse("run-9", "ok"));
        ChatAppService chats = chats(executor, captured, attached);

        RequestIdContext.set("req-9");
        chats.chat(request("hi", AccessChannel.WEB));

        assertThat(captured.requestId).isEqualTo("req-9");
    }

    /** 成功时记下回复标识，输出超过 40 个字符被截断。WEB 主路径 trigger=USER。 */
    @Test
    void successStoresRunIdAndShortSummary() {
        Captured captured = new Captured();
        AtomicReference<String> attached = new AtomicReference<>();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.execute(any())).thenReturn(new AgentResponse("run-1", "y".repeat(50)));
        ChatAppService chats = chats(executor, captured, attached);

        AgentResponse response = chats.chat(request("x".repeat(50), AccessChannel.WEB));

        assertThat(response.runId()).isEqualTo("run-1");
        assertThat(captured.status).isEqualTo(RunLog.SUCCEEDED);
        assertThat(captured.runId).isEqualTo("run-1");
        assertThat(captured.trigger).isEqualTo("USER");
        // 摘要上限是 RunSummaries.LIMIT(200)，50 字不该再被截——原来按列表标题的 40 裁，这里跟着改。
        assertThat(captured.input).hasSize(50);
        assertThat(captured.output).hasSize(50);
        assertThat(captured.errorCode).isNull();
        assertThat(attached.get()).isEqualTo("run-1");
        assertThat(captured.steps).containsExactly(new RunStep(RunStep.REASONING, null, RunLog.SUCCEEDED));
    }

    /** 旧 /api/chat 显式 channel=API 须改走 /api/agent/chat*。 */
    @Test
    void explicitApiChannelRejected() {
        AgentExecutor executor = mock(AgentExecutor.class);
        ChatAppService chats = chats(executor, new Captured(), new AtomicReference<>());

        assertThatThrownBy(() -> chats.chat(request("hi", AccessChannel.API)))
                .hasMessageContaining("/api/agent/chat");
    }

    /** 失败只留异常类型。异常原文里的输入不会进记录，异常仍向外抛。 */
    @Test
    void failureKeepsExceptionTypeOnly() {
        Captured captured = new Captured();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.execute(any())).thenThrow(new IllegalStateException("用户原文不要入库"));
        ChatAppService chats = chats(executor, captured, new AtomicReference<>());

        assertThatThrownBy(() -> chats.chat(request("hi", null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(captured.status).isEqualTo(RunLog.FAILED);
        assertThat(captured.errorCode).isEqualTo("IllegalStateException");
        assertThat(captured.output).isEmpty();
        assertThat(captured.steps).containsExactly(new RunStep(RunStep.REASONING, null, RunLog.FAILED));
    }

    /** 记录抛错时回复仍然返回。 */
    @Test
    void recordFailureDoesNotHideReply() {
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.execute(any())).thenReturn(new AgentResponse("run-2", "ok"));
        RunLog runs = (tenant, user, session, agent, trigger, status, runId, requestId, clientIp, input, output, error, steps, started) -> {
            throw new IllegalStateException("db down");
        };
        ChatAppService chats = service(executor, runs, (tenant, user, session, agent, channel, text) -> {
        });

        assertThat(chats.chat(request("hi", null)).text()).isEqualTo("ok");
    }

    /** 流正常结束记成功，并摘出结果事件里的短文本。 */
    @Test
    void streamSuccessUsesResultText() {
        Captured captured = new Captured();
        AtomicReference<String> attached = new AtomicReference<>();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.stream(any())).thenReturn(Flux.just(
                new AgentStreamEvent("text_block_delta", "片段"),
                new AgentStreamEvent("tool_call_start", "shell"),
                new AgentStreamEvent("require_user_confirm", "shell, http"),
                new AgentStreamEvent("agent_result", "z".repeat(50))));
        ChatAppService chats = chats(executor, captured, attached);

        chats.stream(request("hi", null)).blockLast();

        assertThat(captured.status).isEqualTo(RunLog.SUCCEEDED);
        assertThat(captured.output).hasSize(50);
        assertThat(captured.errorCode).isNull();
        assertThat(attached.get()).isEqualTo(captured.runId);
        // 工具与审批只看到「开始」，状态是 STARTED，不是成功。
        assertThat(captured.steps).containsExactly(
                new RunStep(RunStep.TOOL, "shell", RunStep.STARTED),
                new RunStep(RunStep.APPROVAL, "shell", RunStep.STARTED),
                new RunStep(RunStep.APPROVAL, "http", RunStep.STARTED),
                new RunStep(RunStep.REASONING, null, RunLog.SUCCEEDED));
    }

    /** 流报错记失败，并把错误码当事件回给前端；异常类型来自错误对象，不来自原文。 */
    @Test
    void streamErrorStoresType() {
        Captured captured = new Captured();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.stream(any())).thenReturn(Flux.error(new IllegalArgumentException("secret")));
        ChatAppService chats = chats(executor, captured, new AtomicReference<>());

        List<AgentStreamEvent> events = chats.stream(request("hi", null)).collectList().block();

        assertThat(events).isNotNull();
        assertThat(events).extracting(AgentStreamEvent::type)
                .containsExactly(AgentStreamEvent.ERROR);
        assertThat(events.get(0).text()).isEqualTo("IllegalArgumentException");
        assertThat(captured.status).isEqualTo(RunLog.FAILED);
        assertThat(captured.errorCode).isEqualTo("IllegalArgumentException");
        assertThat(captured.steps).containsExactly(new RunStep(RunStep.REASONING, null, RunLog.FAILED));
    }

    /**
     * WEB 显式给已注册的非 main 标识时，原样写进 AgentRequest 交给 Gateway 路由。
     */
    @Test
    void webExplicitRegisteredAgentReachesGateway() {
        Captured captured = new Captured();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.supportsChatAgent("rag-v1")).thenReturn(true);
        when(executor.execute(any())).thenReturn(new AgentResponse("run-1", "ok"));
        ChatAppService chats = chats(executor, captured, new AtomicReference<>());
        TenantContext.set("t");
        UserContext.set("u");

        chats.chat(new ChatRequest("rag-v1", "t", "u", "s", null, "hi", AccessChannel.WEB));

        ArgumentCaptor<AgentRequest> captor = ArgumentCaptor.forClass(AgentRequest.class);
        verify(executor).execute(captor.capture());
        assertThat(captor.getValue().agentId()).isEqualTo("rag-v1");
    }

    /**
     * WEB 不给标识时仍走 main（AgentRequest.agentId 留空），会话归属记到主产品。
     */
    @Test
    void webBlankAgentStaysMainButSessionGoesToMain() {
        Captured captured = new Captured();
        AgentExecutor executor = mock(AgentExecutor.class);
        when(executor.execute(any())).thenReturn(new AgentResponse("run-1", "ok"));
        AtomicReference<String> sessionAgent = new AtomicReference<>();
        SessionIndex sessions = (tenant, user, session, agentId, channel, text) -> sessionAgent.set(agentId);
        ChatAppService chats = service(executor, captured, sessions);

        chats.chat(request("hi", AccessChannel.WEB));

        ArgumentCaptor<AgentRequest> captor = ArgumentCaptor.forClass(AgentRequest.class);
        verify(executor).execute(captor.capture());
        assertThat(captor.getValue().agentId()).isNull();
        assertThat(sessionAgent.get()).isEqualTo("product-agent");
    }

    /**
     * 显式给未注册标识：拒绝，不调执行器。
     */
    @Test
    void webUnknownAgentIsRejected() {
        AgentExecutor executor = mock(AgentExecutor.class);
        ChatAppService chats = chats(executor, new Captured(), new AtomicReference<>());
        TenantContext.set("t");
        UserContext.set("u");

        assertThatThrownBy(() -> chats.chat(
                        new ChatRequest("ghost-v1", "t", "u", "s", null, "hi", AccessChannel.WEB)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).errorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
        verify(executor, never()).execute(any());
    }

    /**
     * 只走专有入口的 docs-v1 仍被拒绝，不能从 WEB 通用对话进入。
     */
    @Test
    void webDocsAgentIsStillRejected() {
        AgentExecutor executor = mock(AgentExecutor.class);
        ChatAppService chats = chats(executor, new Captured(), new AtomicReference<>());
        TenantContext.set("t");
        UserContext.set("u");

        assertThatThrownBy(() -> chats.chat(
                        new ChatRequest("docs-v1", "t", "u", "s", null, "hi", AccessChannel.WEB)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).errorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
        verify(executor, never()).execute(any());
    }

    /** 拼一个不查库的对话服务。额度不限制。 */
    private static ChatAppService chats(AgentExecutor executor, Captured captured, AtomicReference<String> attached) {
        SessionIndex sessions = new SessionIndex() {
            /** 会话列表不在这次测试里。 */
            @Override
            public void record(
                    String tenantId, String userId, String sessionId, String agentId, String channel, String text) {
            }

            /** 只记住运行标识。 */
            @Override
            public void attachRun(String tenantId, String userId, String sessionId, String runId) {
                attached.set(runId);
            }
        };
        return service(executor, captured, sessions);
    }

    /** 执行器、记录器和会话索引都由测试传入。 */
    private static ChatAppService service(AgentExecutor executor, RunLog runs, SessionIndex sessions) {
        return new ChatAppService(
                executor,
                (key, variables, fallback) -> fallback,
                new TestSemanticProvider(),
                new QuotaGuard(new FakeCacheFacade(), new AccessLimitProperties(), Clock.systemUTC()),
                new ConcurrentRunGuard(new FakeCacheFacade(), 120),
                sessions,
                runs,
                tenantId -> {
                },
                (tenantId, userId) -> {
                },
                (tenantId, userId, sessionId) -> {
                },
                new AbsentChatMessageStore(), ChatAppServiceFixtures.emptyAttachmentSupport(), ChatAppServiceFixtures.emptyCatalogs());
    }

    /** 最小请求。身份放进登录会话所在的线程，不靠请求体。 */
    private static ChatRequest request(String text, AccessChannel channel) {
        TenantContext.set("t");
        UserContext.set("u");
        return new ChatRequest(null, "t", "u", "s", null, text, channel);
    }

    /** 记下最后一次运行记录。 */
    private static final class Captured implements RunLog {

        private String status;

        private String runId;

        private String requestId;

        private String trigger;

        private String agentId;

        private String input;

        private String output;

        private String errorCode;

        private List<RunStep> steps = List.of();

        /** 保存调用参数。测试结束后再断言。 */
        @Override
        public void complete(
                String tenantId,
                String userId,
                String sessionId,
                String agentId,
                String trigger,
                String status,
                String runId,
                String requestId,
                String clientIp,
                String inputSummary,
                String outputSummary,
                String errorCode,
                List<RunStep> steps,
                long startedNanos) {
            this.trigger = trigger;
            this.agentId = agentId;
            this.status = status;
            this.runId = runId;
            this.requestId = requestId;
            this.input = inputSummary;
            this.output = outputSummary;
            this.errorCode = errorCode;
            this.steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }
}
