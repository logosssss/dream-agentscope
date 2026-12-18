package com.zhu.access.application.chat.run;

/**
 * 一次运行里的一步。只描述类型和工具名，不带参数或正文。
 *
 * @param stepType REASONING、TOOL 或 APPROVAL
 * @param toolId 工具名。推理步骤为空
 * @param status SUCCEEDED、FAILED、SKIPPED 或 STARTED
 */
public record RunStep(String stepType, String toolId, String status) {

    /** 模型给出回复。 */
    public static final String REASONING = "REASONING";

    /** 开始调用工具。只表示看到了开始事件。 */
    public static final String TOOL = "TOOL";

    /** 发出了待确认。不表示用户已经决定。 */
    public static final String APPROVAL = "APPROVAL";

    /** 调用被取消，这一步没有结果。 */
    public static final String SKIPPED = "SKIPPED";

    /**
     * 已经发出，但结果未知。工具与审批步骤用它——流里只推了「开始」，没有任何成功回执。
     *
     * <p>以前这两类步骤写的是 SUCCEEDED，管理端回查会显示「工具成功」，而实际情况可能是还在等审批
     * 或调用失败。要判断成功只能看审计事件，不要看这里。
     */
    public static final String STARTED = "STARTED";
}
