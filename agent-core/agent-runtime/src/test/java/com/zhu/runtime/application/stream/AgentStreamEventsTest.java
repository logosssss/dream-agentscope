package com.zhu.runtime.application.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhu.runtime.api.agent.AgentStreamEvent;
import org.junit.jupiter.api.Test;

/**
 * 框架枚举名到对外事件名的翻译表。改框架版本时名字不该跟着漂。
 */
class AgentStreamEventsTest {

    /** 四个带正文语义的事件，名字固定。 */
    @Test
    void mapsKnownTypes() {
        assertThat(AgentStreamEvents.typeOf("TEXT_BLOCK_DELTA")).isEqualTo(AgentStreamEvent.TEXT_BLOCK_DELTA);
        assertThat(AgentStreamEvents.typeOf("TOOL_CALL_START")).isEqualTo(AgentStreamEvent.TOOL_CALL_START);
        assertThat(AgentStreamEvents.typeOf("REQUIRE_USER_CONFIRM"))
                .isEqualTo(AgentStreamEvent.REQUIRE_USER_CONFIRM);
        assertThat(AgentStreamEvents.typeOf("AGENT_RESULT")).isEqualTo(AgentStreamEvent.AGENT_RESULT);
    }

    /** 没登记的事件保留原名（排障要看），但要告警一次——防止改框架后语义静默消失。 */
    @Test
    void passesThroughUnknownTypes() {
        assertThat(AgentStreamEvents.typeOf("SOME_NEW_FRAMEWORK_EVENT")).isEqualTo("some_new_framework_event");
    }

    /** 空值不抛，落到 unknown。 */
    @Test
    void nullBecomesUnknown() {
        assertThat(AgentStreamEvents.typeOf(null)).isEqualTo(AgentStreamEvent.UNKNOWN);
        assertThat(AgentStreamEvents.typeOf("  ")).isEqualTo(AgentStreamEvent.UNKNOWN);
    }
}
