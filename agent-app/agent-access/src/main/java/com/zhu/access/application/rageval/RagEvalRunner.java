package com.zhu.access.application.rageval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.access.api.dto.rageval.RagEvalModels.RunSummary;
import com.zhu.access.application.chat.ConcurrentGate;
import com.zhu.access.application.knowledge.RetrievalTraceRecorder;
import com.zhu.access.infrastructure.persistence.rageval.RagEvalRepository;
import com.zhu.access.infrastructure.persistence.rageval.RagEvalRepository.ItemRow;
import com.zhu.access.infrastructure.persistence.rageval.RagEvalRepository.Usage;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.util.UtcTimes;
import com.zhu.runtime.api.agent.AgentExecutor;
import com.zhu.runtime.api.agent.AgentRequest;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 用户端 RAG 评测执行器：后台单线程逐题顺序执行（同一用户同一时间只允许一个进行中的运行）。
 *
 * <p>每题：rag-v1 真实回答一次（内部会话，不进 /rag 会话列表）→ 收集检索事件（落 kb_retrieval_trace）
 * → LLM-as-Judge 四维打分 → 按 {@link RagEvalScorer} 算检索指标与通过 → 落 rag_eval_item。
 * 单题失败只标该题 FAILED 并继续下一题；运行收尾的汇总指标由库里逐题结果现算。
 */
@Service
public class RagEvalRunner {

    private static final Logger log = Logger.getLogger(RagEvalRunner.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_ERROR = 512;

    private final ObjectProvider<RagEvalRepository> repositories;
    private final ObjectProvider<AgentExecutor> executors;
    private final ObjectProvider<LlmJudgeClient> judges;
    private final ObjectProvider<RetrievalTraceRecorder> traces;
    private final ConcurrentGate concurrent;
    private final long itemTimeoutSeconds;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "rag-eval-runner");
        thread.setDaemon(true);
        return thread;
    });

    public RagEvalRunner(
            ObjectProvider<RagEvalRepository> repositories,
            ObjectProvider<AgentExecutor> executors,
            ObjectProvider<LlmJudgeClient> judges,
            ObjectProvider<RetrievalTraceRecorder> traces,
            ConcurrentGate concurrent,
            @Value("${agentscope.rag-eval.item-timeout-seconds:180}") long itemTimeoutSeconds) {
        this.repositories = repositories;
        this.executors = executors;
        this.judges = judges;
        this.traces = traces;
        this.concurrent = concurrent;
        this.itemTimeoutSeconds = itemTimeoutSeconds < 10 ? 10 : itemTimeoutSeconds;
    }

    /** 提交一次后台运行；立即返回，进度看 rag_eval_run / rag_eval_item。 */
    public void submit(String tenantId, String userId, String evalRunId) {
        worker.submit(() -> run(tenantId, userId, evalRunId));
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }

    void run(String tenantId, String userId, String evalRunId) {
        RagEvalRepository repo = repositories.getIfAvailable();
        if (repo == null) {
            return;
        }
        String tenant = tenantId == null ? "" : tenantId;
        AgentExecutor executor = executors.getIfAvailable();
        LlmJudgeClient judge = judges.getIfAvailable();
        if (executor == null || judge == null) {
            repo.finishRun(evalRunId, tenant, userId, "FAILED", "evaluation runtime unavailable", now());
            return;
        }
        RunSummary run = repo.findRun(evalRunId, tenant, userId);
        if (run == null || repo.markRunRunning(evalRunId, tenant, userId, now()) < 1) {
            return;
        }
        try {
            for (ItemRow item : repo.listItems(evalRunId, tenant, userId)) {
                repo.markItemRunning(item.itemId(), tenant, userId, now());
                Collected collected;
                try {
                    collected = collectAnswer(executor, tenant, userId, item);
                } catch (RuntimeException ex) {
                    // 回答阶段就失败（超时、模型报错、空回复、并发/额度）：只标失败原因。
                    repo.failItem(item.itemId(), tenant, userId, shortError(ex), now());
                    continue;
                }
                Usage usage = repo.usageBySession(tenant, userId, item.sessionId());
                try {
                    LlmJudgeClient.JudgeScore score = judge.judge(
                            run.judgeModel(), item.question(), collected.answer(), contexts(collected.calls()),
                            item.expectedAnswer());
                    double composite = RagEvalScorer.composite(collected.retrieval().mrr(), score.average());
                    boolean autoPass = RagEvalScorer.autoPass(composite);
                    repo.finishItem(
                            item.itemId(), tenant, userId, collected.answer(),
                            score.relevance(), score.faithfulness(), score.hallucination(), score.toxicity(),
                            score.reason(), collected.retrieval().hit(), collected.retrieval().hitRank(),
                            collected.retrieval().mrr(), collected.avgVectorScore(), collected.avgRerankScore(),
                            collected.retrievalCalls(), collected.latencyMs(),
                            usage.tokens() + score.tokens(), usage.cost(), autoPass, now());
                } catch (RuntimeException ex) {
                    // 裁判失败（模型不可用/超时/输出无法解析）：保留已得到的回答、检索过程与耗时，
                    // 只把这一题标 FAILED，方便在详情里排查；裁判分与通过标记保持空。
                    repo.failItemPartial(
                            item.itemId(), tenant, userId, shortError(ex), collected.answer(),
                            collected.retrieval().hit(), collected.retrieval().hitRank(), collected.retrieval().mrr(),
                            collected.avgVectorScore(), collected.avgRerankScore(), collected.retrievalCalls(),
                            collected.latencyMs(), usage.tokens(), usage.cost(), now());
                }
            }
            repo.finishRun(evalRunId, tenant, userId, "SUCCEEDED", null, now());
        } catch (RuntimeException ex) {
            log.warning("rag eval run failed: " + ex.getClass().getSimpleName());
            repo.finishRun(evalRunId, tenant, userId, "FAILED", "run failed: " + ex.getClass().getSimpleName(), now());
        }
    }

    private Collected collectAnswer(AgentExecutor executor, String tenant, String userId, ItemRow item) {
        ConcurrentGate.Slot slot = concurrent.open(tenant);
        long started = System.currentTimeMillis();
        try {
            String sessionId = item.sessionId();
            AgentRequest request = new AgentRequest(
                    "rag-v1", tenant, userId, sessionId, "", item.question(), List.of());
            StringBuilder deltas = new StringBuilder();
            AtomicReference<String> finalText = new AtomicReference<>();
            AtomicReference<String> streamError = new AtomicReference<>();
            List<KnowledgeRetrievalDetail> calls = new ArrayList<>();
            try {
                executor.stream(request).doOnNext(event -> {
                if (event == null) {
                    return;
                }
                if (AgentStreamEvent.TEXT_BLOCK_DELTA.equals(event.type())) {
                    if (event.text() != null) {
                        deltas.append(event.text());
                    }
                } else if (AgentStreamEvent.AGENT_RESULT.equals(event.type())) {
                    finalText.set(event.text());
                } else if (AgentStreamEvent.ERROR.equals(event.type())) {
                    streamError.set(event.text());
                } else if (AgentStreamEvent.KNOWLEDGE_RETRIEVAL.equals(event.type())) {
                    try {
                        KnowledgeRetrievalDetail detail =
                                JSON.readValue(event.text(), KnowledgeRetrievalDetail.class);
                        if (detail != null) {
                            calls.add(detail);
                            RetrievalTraceRecorder recorder = traces.getIfAvailable();
                            if (recorder != null) {
                                recorder.record(detail, tenant, userId);
                            }
                        }
                    } catch (Exception ex) {
                        log.warning("rag eval retrieval event parse failed");
                    }
                }
                }).blockLast(Duration.ofSeconds(itemTimeoutSeconds));
            } catch (IllegalStateException timeout) {
                if (timeout.getMessage() != null && timeout.getMessage().toLowerCase().contains("timeout")) {
                    throw new IllegalStateException("item timeout");
                }
                throw timeout;
            }
            if (streamError.get() != null) {
                throw new IllegalStateException("answer failed: " + streamError.get());
            }
            String answer = finalText.get() != null ? finalText.get() : deltas.toString();
            if (answer == null || answer.isBlank()) {
                throw new IllegalStateException("empty answer");
            }
            long latencyMs = System.currentTimeMillis() - started;

            RagEvalScorer.RetrievalScore retrieval = RagEvalScorer.retrieval(calls, item.expectedDocIds());
            return new Collected(
                    answer, retrieval, RagEvalScorer.avgVectorScore(calls), RagEvalScorer.avgRerankScore(calls),
                    calls.size(), latencyMs, calls);
        } finally {
            concurrent.close(slot);
        }
    }

    private static String contexts(List<KnowledgeRetrievalDetail> calls) {
        StringBuilder out = new StringBuilder();
        for (KnowledgeRetrievalDetail call : calls) {
            if (call == null || call.hits() == null) {
                continue;
            }
            for (KnowledgeRetrievalDetail.Hit hit : call.hits()) {
                if (hit == null || hit.content() == null || hit.content().isBlank()) {
                    continue;
                }
                if (out.length() > 0) {
                    out.append("\n\n---\n\n");
                }
                if (hit.titleHint() != null && !hit.titleHint().isBlank()) {
                    out.append("【").append(hit.titleHint()).append("】\n");
                }
                out.append(hit.content());
                if (out.length() >= 12000) {
                    return out.substring(0, 12000);
                }
            }
        }
        return out.toString();
    }

    private static String shortError(RuntimeException ex) {
        String text;
        if (ex instanceof BusinessException) {
            text = ex.getMessage();
        } else if (ex instanceof IllegalStateException && ex.getMessage() != null
                && (ex.getMessage().startsWith("judge") || ex.getMessage().startsWith("answer")
                || ex.getMessage().startsWith("item ")
                || ex.getMessage().startsWith("empty") || ex.getMessage().startsWith("daily")
                || ex.getMessage().startsWith("rate"))) {
            text = ex.getMessage();
        } else {
            text = ex.getClass().getSimpleName();
        }
        if (text == null || text.isBlank()) {
            text = ex.getClass().getSimpleName();
        }
        return text.length() <= MAX_ERROR ? text : text.substring(0, MAX_ERROR);
    }

    private static LocalDateTime now() {
        return UtcTimes.now().truncatedTo(ChronoUnit.MILLIS);
    }

    /** 回答阶段已拿到的结果：实际回答、检索指标、耗时与检索详情（供裁判与失败时保留）。 */
    private record Collected(
            String answer, RagEvalScorer.RetrievalScore retrieval, Double avgVectorScore, Double avgRerankScore,
            int retrievalCalls, long latencyMs, List<KnowledgeRetrievalDetail> calls) {
    }
}
