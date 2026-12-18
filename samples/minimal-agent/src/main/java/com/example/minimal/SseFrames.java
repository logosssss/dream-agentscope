package com.example.minimal;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.Msg;

/**
 * 把框架事件压成两种 SSE 帧。纯映射、无 Spring、无模型调用，方便单测。
 *
 * <p>两条语义来自本仓库《04 SSE 流式》：{@code text_block_delta} 是追加，
 * {@code agent_result} 是结束态全文、收到即整段替换。其它事件（思考、工具等）这里不推，
 * 生产中可按需再映射。
 */
public final class SseFrames {

    /** 文本增量：前端接在上一段后面。 */
    public static final String TEXT_BLOCK_DELTA = "text_block_delta";

    /** 结束态全文：前端整段替换。 */
    public static final String AGENT_RESULT = "agent_result";

    /** 一帧的对外形状：type + text。 */
    public record Frame(String type, String text) {
    }

    private SseFrames() {
    }

    /** 不是这两种事件时返回 null，由调用方过滤。 */
    public static Frame from(AgentEvent event) {
        if (event instanceof TextBlockDeltaEvent delta) {
            return new Frame(TEXT_BLOCK_DELTA, delta.getDelta() == null ? "" : delta.getDelta());
        }
        if (event instanceof AgentResultEvent result) {
            Msg message = result.getResult();
            if (message == null || message.getTextContent() == null) {
                return new Frame(AGENT_RESULT, "");
            }
            return new Frame(AGENT_RESULT, message.getTextContent());
        }
        return null;
    }
}
