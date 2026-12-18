package com.zhu.access.application.chat.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.SignalType;

/**
 * WEB 和 API 共用的步骤折叠。不启动 Spring。
 */
class StreamRunStepsTest {

    /** 结果文本进摘要，工具名拆开，最后补一步成功的推理。 */
    @Test
    void foldsToolsAndResult() {
        ConcurrentLinkedQueue<AgentStreamEvent> seen = new ConcurrentLinkedQueue<>();
        RunTranscript transcript = new RunTranscript();
        StreamRunSteps.observe(transcript, seen, null);
        StreamRunSteps.observe(transcript, seen, new AgentStreamEvent(AgentStreamEvent.TEXT_BLOCK_DELTA, "hi"));
        StreamRunSteps.observe(transcript, seen, new AgentStreamEvent(AgentStreamEvent.TOOL_CALL_START, "search, "));
        StreamRunSteps.observe(
                transcript, seen, new AgentStreamEvent(AgentStreamEvent.REQUIRE_USER_CONFIRM, "write_file"));
        StreamRunSteps.observe(transcript, seen, new AgentStreamEvent(AgentStreamEvent.AGENT_RESULT, "done"));

        assertThat(transcript.text()).isEqualTo("done");
        // 工具和审批只看到「开始」，状态必须是 STARTED，不能写成成功。
        assertThat(StreamRunSteps.from(seen, RunLog.SUCCEEDED))
                .containsExactly(
                        new RunStep(RunStep.TOOL, "search", RunStep.STARTED),
                        new RunStep(RunStep.APPROVAL, "write_file", RunStep.STARTED),
                        new RunStep(RunStep.REASONING, null, RunLog.SUCCEEDED));
    }

    /** 没有结束帧时，草稿兜底：取消那一轮也能看到已经生成了多少。 */
    @Test
    void keepsDraftWithoutFinalFrame() {
        RunTranscript transcript = new RunTranscript();
        ConcurrentLinkedQueue<AgentStreamEvent> seen = new ConcurrentLinkedQueue<>();
        StreamRunSteps.observe(transcript, seen, new AgentStreamEvent(AgentStreamEvent.TEXT_BLOCK_DELTA, "半句"));
        StreamRunSteps.observe(transcript, seen, new AgentStreamEvent(AgentStreamEvent.TEXT_BLOCK_DELTA, "话"));
        assertThat(transcript.text()).isEqualTo("半句话");
    }

    /** 步骤数有上限，模型反复调工具时不会把运行记录撑爆。 */
    @Test
    void capsRecordedSteps() {
        RunTranscript transcript = new RunTranscript();
        ConcurrentLinkedQueue<AgentStreamEvent> seen = new ConcurrentLinkedQueue<>();
        for (int i = 0; i < StreamRunSteps.MAX_STEPS + 20; i++) {
            StreamRunSteps.observe(
                    transcript, seen, new AgentStreamEvent(AgentStreamEvent.TOOL_CALL_START, "tool" + i));
        }
        assertThat(seen).hasSize(StreamRunSteps.MAX_STEPS);
        assertThat(StreamRunSteps.from(seen, RunLog.SUCCEEDED)).hasSize(StreamRunSteps.MAX_STEPS + 1);
    }

    /** 取消把推理记成跳过。同步失败只有一步失败的推理。 */
    @Test
    void cancelledAndFailedReasoning() {
        assertThat(StreamRunSteps.reasoningOnly(RunLog.CANCELLED))
                .containsExactly(new RunStep(RunStep.REASONING, null, RunStep.SKIPPED));
        assertThat(StreamRunSteps.reasoningOnly(RunLog.FAILED))
                .containsExactly(new RunStep(RunStep.REASONING, null, RunLog.FAILED));
        assertThat(StreamRunSteps.statusOf(SignalType.ON_COMPLETE)).isEqualTo(RunLog.SUCCEEDED);
        assertThat(StreamRunSteps.statusOf(SignalType.CANCEL)).isEqualTo(RunLog.CANCELLED);
        assertThat(StreamRunSteps.statusOf(SignalType.ON_ERROR)).isEqualTo(RunLog.FAILED);
        String longName = "t".repeat(130);
        ConcurrentLinkedQueue<AgentStreamEvent> seen = new ConcurrentLinkedQueue<>();
        seen.add(new AgentStreamEvent(AgentStreamEvent.TOOL_CALL_START, longName));
        assertThat(StreamRunSteps.from(seen, RunLog.SUCCEEDED).get(0).toolId()).hasSize(128);
    }
}
