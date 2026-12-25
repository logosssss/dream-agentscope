package com.zhu.access.application.bot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zhu.access.application.chat.BotChatAppService;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class BotInboundServiceTest {

    private static final BotRegistryEntry BOT =
            new BotRegistryEntry("wecom-test", "t1", "wecom", "企微测试", true, "REF");

    private BotBindService bindings;
    private BotChatAppService chats;
    private BotInboundService service;

    @BeforeEach
    void setUp() {
        bindings = mock(BotBindService.class);
        chats = mock(BotChatAppService.class);
        service = new BotInboundService(bindings, chats);
    }

    @Test
    void singleChatUnboundPromptsToBind() {
        when(bindings.findBinding("wecom-test", "u-ext")).thenReturn(Optional.empty());
        List<AgentStreamEvent> events = service.handle(BOT, request("single", "hi", false, "u-ext", "chat-1"))
                .collectList().block();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).type()).isEqualTo(AgentStreamEvent.AGENT_RESULT);
        assertThat(events.get(0).text()).contains("绑定");
        verify(chats, never()).stream(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void singleChatBoundExecutesThroughBotChatAndDerivesStableSession() {
        when(bindings.findBinding("wecom-test", "u-ext"))
                .thenReturn(Optional.of(new BotUserBinding(1L, "t1", "wecom", "wecom-test", "u-ext", "platform-u")));
        when(chats.stream(anyString(), anyString(), anyString(), anyString()))
                .thenAnswer(inv -> Flux.just(new AgentStreamEvent(
                        AgentStreamEvent.AGENT_RESULT, "reply:" + inv.getArgument(2))));
        String session1 = BotInboundService.sessionId("single", "t1", "wecom-test", "u-ext");
        assertThat(session1).startsWith("bot-single-").hasSizeLessThanOrEqualTo(128);
        assertThat(session1).isEqualTo(BotInboundService.sessionId("single", "t1", "wecom-test", "u-ext"));

        List<AgentStreamEvent> events = service.handle(BOT, request("single", "吃什么", false, "u-ext", "chat-1"))
                .collectList().block();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).text()).isEqualTo("reply:" + session1);
        verify(chats).stream("t1", "platform-u", session1, "吃什么");
    }

    @Test
    void bindCommandConsumesCodeInSingleChatOnly() {
        when(bindings.bindByCode("t1", "ABCD2345", "wecom", "wecom-test", "u-ext")).thenReturn("platform-u");
        List<AgentStreamEvent> events = service.handle(BOT, request("single", "绑定 ABCD2345", false, "u-ext", "chat-1"))
                .collectList().block();
        assertThat(events.get(0).text()).contains("绑定成功");
        verify(bindings).bindByCode("t1", "ABCD2345", "wecom", "wecom-test", "u-ext");
    }

    @Test
    void groupAllowsNonMentionedButStillRequiresWhitelistAndBinding() {
        when(bindings.findEnabledGroup("wecom-test", "group-1")).thenReturn(Optional.empty());
        List<AgentStreamEvent> notWhitelisted = service.handle(
                BOT, request("group", "hi", false, "u-ext", "group-1")).collectList().block();
        assertThat(notWhitelisted.get(0).text()).contains("尚未开通");

        when(bindings.findEnabledGroup("wecom-test", "group-1")).thenReturn(
                Optional.of(new BotGroup(1L, "t1", "wecom", "wecom-test", "group-1", "测试群", true)));
        when(bindings.findBinding("wecom-test", "u-ext")).thenReturn(Optional.empty());
        List<AgentStreamEvent> unbound = service.handle(
                BOT, request("group", "hi", false, "u-ext", "group-1")).collectList().block();
        assertThat(unbound.get(0).text()).contains("单聊");

        when(bindings.findBinding("wecom-test", "u-ext")).thenReturn(
                Optional.of(new BotUserBinding(1L, "t1", "wecom", "wecom-test", "u-ext", "platform-u")));
        when(chats.streamGroup(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Flux.just(new AgentStreamEvent(AgentStreamEvent.AGENT_RESULT, "group reply")));
        List<AgentStreamEvent> executed = service.handle(
                BOT, request("group", "hi", false, "u-ext", "group-1")).collectList().block();
        assertThat(executed.get(0).text()).isEqualTo("group reply");
        String groupSession = BotInboundService.sessionId("group", "t1", "wecom-test", "group-1");
        String groupPrincipal = BotInboundService.groupPrincipal("t1", "wecom-test", "group-1");
        assertThat(groupSession).startsWith("bot-group-");
        assertThat(groupPrincipal).startsWith("bot-group-").isNotEqualTo(groupSession);
        verify(chats).streamGroup("t1", "platform-u", groupPrincipal, groupSession, "hi");
    }

    private static BotChatRequest request(
            String chatType, String text, boolean mentioned, String externalUser, String externalChat) {
        return new BotChatRequest(
                "wecom-test", "wecom", "msg-" + externalChat, externalUser, externalChat,
                chatType, mentioned, text);
    }
}
