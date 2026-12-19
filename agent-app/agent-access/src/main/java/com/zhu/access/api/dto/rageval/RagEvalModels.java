package com.zhu.access.api.dto.rageval;

import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.util.List;

/**
 * 用户端 RAG 评测的接口模型。字段与 rag_eval_* 四张表对应，时间一律 UTC 无时区后缀。
 */
public final class RagEvalModels {

    private RagEvalModels() {
    }

    /** 数据集列表一行（带用例数）。 */
    public record DatasetView(
            String datasetId,
            String name,
            String description,
            int caseCount,
            String createdAt,
            String updatedAt) {
    }

    /** 用例一行。expectedDocIds 可空/空列表。 */
    public record CaseView(
            String caseId,
            String datasetId,
            int caseNo,
            String question,
            String expectedAnswer,
            List<String> expectedDocIds,
            String category) {
    }

    /** 一次评测运行的汇总。分数 0~1，越高越好；未算出的指标为 null。 */
    public record RunSummary(
            String evalRunId,
            String datasetId,
            String datasetName,
            String judgeModel,
            String status,
            int totalCases,
            int completedCases,
            Double avgRelevance,
            Double avgFaithfulness,
            Double avgHallucination,
            Double avgToxicity,
            Double avgAnswerScore,
            Double hitAtK,
            Double mrr,
            Double autoPassRate,
            Double finalPassRate,
            Double avgLatencyMs,
            Long totalTokens,
            Double totalCost,
            String errorMsg,
            String createdAt,
            String startedAt,
            String finishedAt) {
    }

    /** 逐题结果（运行详情用）。retrievals 是该题检索详情，按调用顺序。 */
    public record ItemView(
            String itemId,
            String caseId,
            int caseNo,
            String question,
            String expectedAnswer,
            List<String> expectedDocIds,
            String category,
            String status,
            String errorMsg,
            String actualAnswer,
            Double relevance,
            Double faithfulness,
            Double hallucination,
            Double toxicity,
            String judgeReason,
            Boolean hit,
            Integer hitRank,
            Double mrr,
            Double avgVectorScore,
            Double avgRerankScore,
            int retrievalCalls,
            Long latencyMs,
            Long tokens,
            Double costAmount,
            Boolean autoPass,
            Boolean finalPass,
            boolean manualOverride,
            List<KnowledgeRetrievalDetail> retrievals) {
    }

    /** 运行详情：汇总 + 逐题。 */
    public record RunDetail(RunSummary run, List<ItemView> items) {
    }

    public record DatasetRequest(String name, String description) {
    }

    public record CaseRequest(
            String question,
            String expectedAnswer,
            List<String> expectedDocIds,
            String category) {
    }

    public record StartRequest(String datasetId, String judgeModel) {
    }

    /** passed 为 null 时清除人工改判，恢复自动结果。 */
    public record OverrideRequest(Boolean passed) {
    }

    /** 运行详情接口返回的包装，避免顶层泛型嵌套过长。 */
    public static final List<String> JUDGE_MODELS = List.of("qwen-plus", "qwen-max");
}
