package com.zhu.access.application.rageval;

import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 评测打分公式（固定口径，结果页会写出来）：
 * <ul>
 *   <li>回答分 = (relevance + faithfulness + hallucination + toxicity) / 4；</li>
 *   <li>检索指标只在用例填了期望文档时有效：Hit@K = 任一命中的 docId 在期望文档集合里，
 *       MRR = 1 / 第一个命中的 rank（找不到为 0）；</li>
 *   <li>综合分 = 0.4 × MRR + 0.6 × 回答分（无期望文档时只用回答分）；</li>
 *   <li>自动通过 = 综合分 ≥ 0.6。</li>
 * </ul>
 */
public final class RagEvalScorer {

    public static final double PASS_SCORE = 0.6;
    public static final double RETRIEVAL_WEIGHT = 0.4;
    public static final double ANSWER_WEIGHT = 0.6;

    private RagEvalScorer() {
    }

    /** 一条命中是否来自期望文档：按 best rank 聚合全部调用。 */
    public record RetrievalScore(Boolean hit, Integer hitRank, Double mrr) {
    }

    /** 期望文档 → 命中判定。期望文档为空时三项都为 null（不参与）。 */
    public static RetrievalScore retrieval(List<KnowledgeRetrievalDetail> calls, List<String> expectedDocIds) {
        if (expectedDocIds == null || expectedDocIds.isEmpty()) {
            return new RetrievalScore(null, null, null);
        }
        Set<String> expected = new HashSet<>(expectedDocIds);
        int best = Integer.MAX_VALUE;
        if (calls != null) {
            for (KnowledgeRetrievalDetail call : calls) {
                if (call == null || call.hits() == null) {
                    continue;
                }
                for (KnowledgeRetrievalDetail.Hit hit : call.hits()) {
                    if (hit != null && expected.contains(hit.docId())) {
                        int rank = hit.rank() < 1 ? 1 : hit.rank();
                        best = Math.min(best, rank);
                    }
                }
            }
        }
        if (best == Integer.MAX_VALUE) {
            return new RetrievalScore(false, null, 0.0);
        }
        return new RetrievalScore(true, best, 1.0 / best);
    }

    /** 全部调用里的命中平均向量相似度；没有分数时 null。 */
    public static Double avgVectorScore(List<KnowledgeRetrievalDetail> calls) {
        double sum = 0;
        int count = 0;
        if (calls != null) {
            for (KnowledgeRetrievalDetail call : calls) {
                if (call == null || call.hits() == null) {
                    continue;
                }
                for (KnowledgeRetrievalDetail.Hit hit : call.hits()) {
                    if (hit != null && hit.vectorScore() != null) {
                        sum += hit.vectorScore();
                        count++;
                    }
                }
            }
        }
        return count == 0 ? null : sum / count;
    }

    /** 全部调用里的命中平均 rerank 分数；没有分数时 null。 */
    public static Double avgRerankScore(List<KnowledgeRetrievalDetail> calls) {
        double sum = 0;
        int count = 0;
        if (calls != null) {
            for (KnowledgeRetrievalDetail call : calls) {
                if (call == null || call.hits() == null) {
                    continue;
                }
                for (KnowledgeRetrievalDetail.Hit hit : call.hits()) {
                    if (hit != null && hit.rerankScore() != null) {
                        sum += hit.rerankScore();
                        count++;
                    }
                }
            }
        }
        return count == 0 ? null : sum / count;
    }

    /** 综合分：有期望文档（mrr 非空）时 0.4×MRR + 0.6×回答分，否则回答分。 */
    public static double composite(Double mrr, double answerAvg) {
        if (mrr == null) {
            return answerAvg;
        }
        return RETRIEVAL_WEIGHT * mrr + ANSWER_WEIGHT * answerAvg;
    }

    /** 自动通过：综合分 ≥ 0.6。 */
    public static boolean autoPass(double composite) {
        return composite >= PASS_SCORE;
    }
}
