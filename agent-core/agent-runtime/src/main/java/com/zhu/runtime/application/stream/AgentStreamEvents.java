package com.zhu.runtime.application.stream;

import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.runtime.domain.ModelTextGuard;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolUseBlock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * 把框架事件收成接入层能直接写出的 SSE 数据。运行层内部使用，不把框架类型漏出去。
 *
 * <p>对外的事件名不完全等于框架枚举名：这里用一张显式映射表翻译，改框架版本时名字不会跟着漂。
 * 没在表里的枚举仍按小写原名透传（保留排障信息），但每个名字只告警一次——**这是为了防止框架改名
 * 后语义静默消失**：以前 {@code AgentResultEvent} 改名，前端收不到 agent_result，表现为「回答不覆盖」，
 * 服务端一点异常都没有。
 */
public final class AgentStreamEvents {

    private static final Logger log = Logger.getLogger(AgentStreamEvents.class.getName());

    /** 框架枚举名 → 对外事件名。只有这四个事件带正文语义。 */
    private static final Map<String, String> TYPES = Map.of(
            "TEXT_BLOCK_DELTA", AgentStreamEvent.TEXT_BLOCK_DELTA,
            "TOOL_CALL_START", AgentStreamEvent.TOOL_CALL_START,
            "REQUIRE_USER_CONFIRM", AgentStreamEvent.REQUIRE_USER_CONFIRM,
            "AGENT_RESULT", AgentStreamEvent.AGENT_RESULT);

    /** 已经告警过的透传枚举名，避免逐帧刷日志。 */
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private AgentStreamEvents() {
    }

    /**
     * 只摘出前端需要的类型和短文本。工具参数和完整提示词不放进 text。
     */
    public static AgentStreamEvent from(AgentEvent event) {
        if (event == null || event.getType() == null) {
            return new AgentStreamEvent(AgentStreamEvent.UNKNOWN, "");
        }
        return new AgentStreamEvent(typeOf(event.getType().name()), textOf(event));
    }

    /** 显式映射优先；没登记的原名透传，并告警一次。 */
    static String typeOf(String frameworkName) {
        if (frameworkName == null || frameworkName.isBlank()) {
            return AgentStreamEvent.UNKNOWN;
        }
        String mapped = TYPES.get(frameworkName);
        if (mapped != null) {
            return mapped;
        }
        if (WARNED.add(frameworkName)) {
            log.warning("unmapped agent event type, passed through as-is: " + frameworkName);
        }
        return frameworkName.toLowerCase();
    }

    /** 按事件种类取短文本。没对应字段时为空串。 */
    private static String textOf(AgentEvent event) {
        if (event instanceof TextBlockDeltaEvent delta) {
            return delta.getDelta() == null ? "" : delta.getDelta();
        }
        if (event instanceof ToolCallStartEvent tool) {
            return tool.getToolCallName() == null ? "" : tool.getToolCallName();
        }
        if (event instanceof RequireUserConfirmEvent confirm) {
            return toolNames(confirm.getToolCalls());
        }
        if (event instanceof AgentResultEvent result) {
            Msg message = result.getResult();
            if (message == null || message.getTextContent() == null) {
                return "";
            }
            return ModelTextGuard.outbound(message.getTextContent());
        }
        return "";
    }

    /** 审批事件只带工具名，不带调用参数。 */
    private static String toolNames(List<ToolUseBlock> calls) {
        if (calls == null || calls.isEmpty()) {
            return "";
        }
        StringBuilder names = new StringBuilder();
        for (ToolUseBlock call : calls) {
            if (call == null || call.getName() == null || call.getName().isBlank()) {
                continue;
            }
            if (!names.isEmpty()) {
                names.append(',');
            }
            names.append(call.getName());
        }
        return names.toString();
    }
}
