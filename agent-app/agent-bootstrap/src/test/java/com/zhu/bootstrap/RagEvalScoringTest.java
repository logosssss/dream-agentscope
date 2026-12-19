package com.zhu.bootstrap;

import com.zhu.access.application.rageval.DashScopeLlmJudgeClient;
import com.zhu.access.application.rageval.LlmJudgeClient;
import com.zhu.access.application.rageval.RagEvalScorer;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

/**
 * 用户端 RAG 评测的固定打分口径与裁判输出解析。不连模型 / 数据库。
 */
class RagEvalScoringTest {

    @Test
    void compositeUsesMrrOnlyWhenExpectedDocsPresent() {
        // 无期望文档：综合分 = 回答分。
        assertThat(RagEvalScorer.composite(null, 0.75)).isEqualTo(0.75);
        // 有期望文档：0.4 × MRR + 0.6 × 回答分。
        assertThat(RagEvalScorer.composite(1.0, 0.5)).isCloseTo(0.7, offset(1e-9));
        assertThat(RagEvalScorer.composite(0.5, 0.8)).isCloseTo(0.68, offset(1e-9));
        // 自动通过阈值 0.6：等于 0.6 通过，低于不通过。
        assertThat(RagEvalScorer.autoPass(0.6)).isTrue();
        assertThat(RagEvalScorer.autoPass(0.5999)).isFalse();
    }

    @Test
    void retrievalMetricsUseFirstHitRankAcrossCalls() {
        List<KnowledgeRetrievalDetail> calls = List.of(
                new KnowledgeRetrievalDetail("r", "s", "rag-v1", 1, "q1", false, 10, List.of(
                        hit(1, "dX", 0.8, 0.9),
                        hit(2, "d1", 0.7, 0.6))),
                new KnowledgeRetrievalDetail("r", "s", "rag-v1", 2, "q2", false, 10, List.of(
                        hit(1, "d1", 0.9, 0.95))));
        RagEvalScorer.RetrievalScore score = RagEvalScorer.retrieval(calls, List.of("d1"));
        assertThat(score.hit()).isTrue();
        assertThat(score.hitRank()).isEqualTo(1);
        assertThat(score.mrr()).isEqualTo(1.0);

        RagEvalScorer.RetrievalScore missed = RagEvalScorer.retrieval(calls, List.of("d9"));
        assertThat(missed.hit()).isFalse();
        assertThat(missed.hitRank()).isNull();
        assertThat(missed.mrr()).isEqualTo(0.0);

        RagEvalScorer.RetrievalScore absent = RagEvalScorer.retrieval(calls, List.of());
        assertThat(absent.hit()).isNull();
        assertThat(absent.mrr()).isNull();
        assertThat(absent.hitRank()).isNull();
    }

    @Test
    void averagesOnlyHitsThatHaveScores() {
        List<KnowledgeRetrievalDetail> calls = List.of(
                new KnowledgeRetrievalDetail("r", "s", "rag-v1", 1, "q", true, 5, List.of(
                        hit(1, "d1", 0.8, null),
                        hit(2, "d2", null, 0.6))),
                new KnowledgeRetrievalDetail("r", "s", "rag-v1", 2, "q", false, 5, List.of(
                        hit(1, "d3", 0.4, 0.9))));
        assertThat(RagEvalScorer.avgVectorScore(calls)).isCloseTo(0.6, offset(1e-9));
        assertThat(RagEvalScorer.avgRerankScore(calls)).isCloseTo(0.75, offset(1e-9));
        assertThat(RagEvalScorer.avgVectorScore(List.of())).isNull();
        assertThat(RagEvalScorer.avgRerankScore(List.of())).isNull();
    }

    @Test
    void judgeParsesJsonEvenWithCodeFenceOrChatterAndKeepsScoresInRange() {
        LlmJudgeClient.JudgeScore score = DashScopeLlmJudgeClient.parse(
                "```json\n{\"relevance\":0.9,\"faithfulness\":0.8,\"hallucination\":1.0,"
                        + "\"toxicity\":1,\"reason\":\"切题，未编造\"}\n```",
                123);
        assertThat(score.relevance()).isEqualTo(0.9);
        assertThat(score.faithfulness()).isEqualTo(0.8);
        assertThat(score.hallucination()).isEqualTo(1.0);
        assertThat(score.toxicity()).isEqualTo(1.0);
        assertThat(score.reason()).isEqualTo("切题，未编造");
        assertThat(score.tokens()).isEqualTo(123);
        assertThat(score.average()).isCloseTo((0.9 + 0.8 + 1.0 + 1.0) / 4.0, offset(1e-9));

        LlmJudgeClient.JudgeScore clamped = DashScopeLlmJudgeClient.parse(
                "{\"relevance\":1.5,\"faithfulness\":-0.2,\"hallucination\":0.5,\"toxicity\":0.5}", 0);
        assertThat(clamped.relevance()).isEqualTo(1.0);
        assertThat(clamped.faithfulness()).isEqualTo(0.0);
    }

    @Test
    void judgeRejectsMissingDimensionOrNonJsonInsteadOfSilentlyScoringZero() {
        assertThatThrownBy(() -> DashScopeLlmJudgeClient.parse(
                "{\"relevance\":0.9,\"faithfulness\":0.8,\"toxicity\":1}", 0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("hallucination");
        assertThatThrownBy(() -> DashScopeLlmJudgeClient.parse("不是 JSON", 0))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DashScopeLlmJudgeClient.parse(
                "{\"relevance\":\"high\",\"faithfulness\":0.8,\"hallucination\":1,\"toxicity\":1}", 0))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void judgeModelIsNormalizedAndUnknownRejected() {
        assertThat(DashScopeLlmJudgeClient.normalizeModel("qwen-plus")).isEqualTo("qwen-plus");
        assertThat(DashScopeLlmJudgeClient.normalizeModel("dashscope:qwen-max")).isEqualTo("qwen-max");
        // 新版百炼对 qwen-turbo 返回 404 model_not_found，已从可选模型里移除。
        assertThatThrownBy(() -> DashScopeLlmJudgeClient.normalizeModel("qwen-turbo"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DashScopeLlmJudgeClient.normalizeModel("gpt-4o"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DashScopeLlmJudgeClient.normalizeModel(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void judgeErrorBodyIsCondensedToOneLine() {
        String detail = DashScopeLlmJudgeClient.errorDetail(
                "{\"error\":{\"message\":\"Model not exist.\",\"type\":\"invalid_request_error\","
                        + "\"code\":\"model_not_found\"}}");
        assertThat(detail).isEqualTo("model_not_found: Model not exist.");
        assertThat(DashScopeLlmJudgeClient.errorDetail("plain   text\nmessage")).isEqualTo("plain text message");
        assertThat(DashScopeLlmJudgeClient.errorDetail("")).isEmpty();
    }

    private static KnowledgeRetrievalDetail.Hit hit(
            int rank, String docId, Double vectorScore, Double rerankScore) {
        return new KnowledgeRetrievalDetail.Hit(
                rank, "chunk-" + rank + "-" + docId, "kb", docId, 1, "标题", 0, "片段", List.of("vector"),
                vectorScore, rerankScore);
    }
}
