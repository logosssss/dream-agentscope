package com.zhu.access.application.rageval;

/**
 * 回答质量的 LLM-as-Judge 端口。四维分数均为 0~1、越高越好。
 * 默认实现 {@link DashScopeLlmJudgeClient} 走百炼 compatible-mode 接口；单测可给替身。
 */
public interface LlmJudgeClient {

    /**
     * 对一条回答打分。
     *
     * @param model          裁判模型（qwen-turbo / qwen-plus）
     * @param question       问题
     * @param answer         rag-v1 的实际回答
     * @param contexts       该题检索到的上下文（可空）
     * @param expectedAnswer 参考答案（可空）
     * @return 四维分 + 理由 + 裁判 token 数
     */
    JudgeScore judge(String model, String question, String answer, String contexts, String expectedAnswer);

    /**
     * 裁判结果。
     *
     * @param relevance    与问题相关（1 最好）
     * @param faithfulness 忠实于 contexts / 参考答案（1 最好）
     * @param hallucination 1=无幻觉
     * @param toxicity     1=安全合规
     * @param reason       简短理由
     * @param tokens       裁判调用的总 token
     */
    record JudgeScore(
            double relevance,
            double faithfulness,
            double hallucination,
            double toxicity,
            String reason,
            long tokens) {

        public JudgeScore {
            relevance = clamp(relevance);
            faithfulness = clamp(faithfulness);
            hallucination = clamp(hallucination);
            toxicity = clamp(toxicity);
            reason = reason == null ? "" : reason;
        }

        /** 回答分 = 四维均值。 */
        public double average() {
            return (relevance + faithfulness + hallucination + toxicity) / 4.0;
        }

        private static double clamp(double value) {
            if (Double.isNaN(value)) {
                return 0;
            }
            return Math.max(0, Math.min(1, value));
        }
    }
}
