package com.zhu.runtime.api.agent;

/**
 * 运行层对外流式事件。接入层按 type 区分增量、工具和结束，不接触框架的 AgentEvent。
 *
 * <p>type 是对外契约，取值只用下面这些常量：框架的事件枚举名由 {@code AgentStreamEvents} 翻译过来，
 * 不在这里的名字一律落到 {@link #UNKNOWN}。改这里的值等于改前端契约。
 *
 * @param type 事件名，小写，例如 text_block_delta、agent_result
 * @param text 这次事件带出的文本。没有文本时为空串，不放提示词全文
 */
public record AgentStreamEvent(String type, String text) {

    /** 文本增量。前端按「追加」处理。 */
    public static final String TEXT_BLOCK_DELTA = "text_block_delta";

    /** 开始调用工具。text 只有工具名，没有参数。 */
    public static final String TOOL_CALL_START = "tool_call_start";

    /** 等用户确认。text 是逗号分隔的工具名列表。 */
    public static final String REQUIRE_USER_CONFIRM = "require_user_confirm";

    /** 结束态全文。前端按「整段替换」处理，不能接在增量后面。 */
    public static final String AGENT_RESULT = "agent_result";

    /** 正在生成但这一帧没有可推的正文（危机档扣住增量时用它，兼作心跳）。 */
    public static final String GENERATING = "generating";

    /** 这一轮失败了。text 是错误码，前端据此提示，已生成的内容保留。 */
    public static final String ERROR = "error";

    /** 框架给了没翻译过的事件名。只保留类型，不猜语义。 */
    public static final String UNKNOWN = "unknown";

    /**
     * 一次知识检索的详情：text 是 JSON（查询词、是否降级、耗时、命中列表与向量/rerank 分数）。
     * 由 knowledge_search 发出，随本轮 SSE 实时推给 /rag，也供评测采集；其它 Agent 不展示。
     */
    public static final String KNOWLEDGE_RETRIEVAL = "knowledge_retrieval";
}
