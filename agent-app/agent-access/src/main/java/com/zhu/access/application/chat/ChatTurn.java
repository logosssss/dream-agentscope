package com.zhu.access.application.chat;

import com.zhu.access.application.chat.run.RunLog;
import com.zhu.access.application.chat.run.RunStep;
import com.zhu.access.application.chat.run.RunTranscript;
import com.zhu.access.application.chat.run.StreamRunSteps;
import com.zhu.common.context.RequestIdContext;
import com.zhu.common.util.Ids;
import com.zhu.runtime.api.agent.AgentResponse;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.logging.Logger;
import reactor.core.publisher.Flux;

/**
 * WEB 与 API、同步与流式共用的一轮收口。发送和落库内容仍由各自入口提供。
 */
public final class ChatTurn {

    private static final Logger log = Logger.getLogger(ChatTurn.class.getName());

    /** 只提供静态方法，不让四个入口各写一份占位释放。 */
    private ChatTurn() {
    }

    /**
     * 请求号在发送前抄走。发送或落库抛错都记一笔失败，然后原样抛出。
     * 名额在失败记录之后释放。
     */
    public static AgentResponse sync(
            ConcurrentGate concurrent,
            ConcurrentGate.Slot slot,
            Runnable remember,
            Supplier<AgentResponse> call,
            Recorder recorder) {
        long started = System.nanoTime();
        String requestId = RequestIdContext.get();
        try {
            remember.run();
            AgentResponse response = call.get();
            recorder.finish(
                    RunLog.SUCCEEDED,
                    response.runId(),
                    response.text(),
                    null,
                    requestId,
                    started,
                    StreamRunSteps.reasoningOnly(RunLog.SUCCEEDED));
            return response;
        } catch (RuntimeException error) {
            recorder.finish(
                    RunLog.FAILED,
                    Ids.newId(),
                    "",
                    error.getClass().getSimpleName(),
                    requestId,
                    started,
                    StreamRunSteps.reasoningOnly(RunLog.FAILED));
            throw error;
        } finally {
            concurrent.close(slot);
        }
    }

    /**
     * 流式回调不在入口线程上，所以请求号在返回 Flux 之前抄走。
     * 准备阶段抛错立刻记失败并放名额；订上之后先落库再放名额。
     *
     * <p>落库仍在收口线程上同步做：换成异步会让「流结束」和「运行记录已落库」脱钩，
     * 前端刚结束就查运行会查不到，代价比省下的那点线程时间大。
     */
    public static Flux<AgentStreamEvent> stream(
            ConcurrentGate concurrent,
            ConcurrentGate.Slot slot,
            Runnable remember,
            Supplier<Flux<AgentStreamEvent>> call,
            Recorder recorder) {
        long started = System.nanoTime();
        String requestId = RequestIdContext.get();
        try {
            remember.run();
            String runId = Ids.newId();
            RunTranscript transcript = new RunTranscript();
            AtomicReference<String> errorCode = new AtomicReference<>();
            ConcurrentLinkedQueue<AgentStreamEvent> seen = new ConcurrentLinkedQueue<>();
            return call.get()
                    .doOnNext(event -> StreamRunSteps.observe(transcript, seen, event))
                    // 错误不往上抛：先在流里回一条 error 事件，前端才知道是「生成中断」而不是网络抖动。
                    .onErrorResume(error -> {
                        String code = error.getClass().getSimpleName();
                        errorCode.set(code);
                        return Flux.just(new AgentStreamEvent(AgentStreamEvent.ERROR, code));
                    })
                    .doFinally(signal -> {
                        // 走过 onErrorResume 的流会以 ON_COMPLETE 收尾，状态要靠错误码纠正回 FAILED。
                        String status = errorCode.get() != null ? RunLog.FAILED : StreamRunSteps.statusOf(signal);
                        String code = RunLog.FAILED.equals(status) ? errorCode.get() : null;
                        logCancelled(status, runId, transcript, started);
                        try {
                            recorder.finish(
                                    status,
                                    runId,
                                    transcript.text(),
                                    code,
                                    requestId,
                                    started,
                                    StreamRunSteps.from(seen, status));
                        } finally {
                            concurrent.close(slot);
                        }
                    });
        } catch (RuntimeException error) {
            try {
                recorder.finish(
                        RunLog.FAILED,
                        Ids.newId(),
                        "",
                        error.getClass().getSimpleName(),
                        requestId,
                        started,
                        StreamRunSteps.reasoningOnly(RunLog.FAILED));
            } finally {
                concurrent.close(slot);
            }
            throw error;
        }
    }

    /** 取消以前只进运行状态，没有一行日志；排查「用户说没收到回复」时分不清取消还是失败。 */
    private static void logCancelled(
            String status, String runId, RunTranscript transcript, long startedNanos) {
        if (!RunLog.CANCELLED.equals(status)) {
            return;
        }
        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000;
        log.info("chat stream cancelled run=" + runId
                + " chars=" + transcript.text().length()
                + " ms=" + elapsedMs);
    }

    /** 四个入口各自决定摘要、触发方式和附件，这里只交结果。 */
    @FunctionalInterface
    public interface Recorder {
        void finish(
                String status,
                String runId,
                String output,
                String errorCode,
                String requestId,
                long startedNanos,
                List<RunStep> steps);
    }
}
