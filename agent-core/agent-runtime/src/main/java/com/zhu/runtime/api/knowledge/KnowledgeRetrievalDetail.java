package com.zhu.runtime.api.knowledge;

import java.util.List;

/**
 * 一次 knowledge_search 调用的可展示详情：查询词、降级标记、耗时与最终命中。
 *
 * <p>由运行层在检索工具里组装，序列化成 {@code AgentStreamEvent(type=knowledge_retrieval, text=JSON)}
 * 随流实时推给前端；接入层在消费流事件时把同一份 JSON 落到 kb_retrieval_trace，
 * 历史会话按 runId / sessionId 回读。
 *
 * @param runId     这一轮的运行标识
 * @param sessionId 会话
 * @param agentId   调用方 Agent
 * @param callNo    本轮内第几次 knowledge_search（从 1 起）
 * @param query     查询词
 * @param degraded  向量路不可用、降级为纯全文检索
 * @param elapsedMs 本次检索耗时（毫秒）
 * @param hits      最终命中，按 rank 升序；可能为空（未命中也记录这次调用）
 */
public record KnowledgeRetrievalDetail(
        String runId,
        String sessionId,
        String agentId,
        int callNo,
        String query,
        boolean degraded,
        long elapsedMs,
        List<Hit> hits) {

    public KnowledgeRetrievalDetail {
        hits = hits == null ? List.of() : List.copyOf(hits);
    }

    /**
     * 一条命中（对应送入模型摘录的一段切块）。
     *
     * @param rank        最终排名（1 起）
     * @param chunkId     切块主键
     * @param kbId        所属知识库
     * @param docId       文档
     * @param version     文档版本
     * @param titleHint   来源标题（文档标题），可空
     * @param chunkIndex  切块序号
     * @param content     切块原文
     * @param paths       命中路径：vector / fulltext，或两者都有
     * @param vectorScore 向量相似度（未走到向量路时为 null）
     * @param rerankScore rerank 相关性分数（重排失败回退或未重排时为 null）
     */
    public record Hit(
            int rank,
            String chunkId,
            String kbId,
            String docId,
            int version,
            String titleHint,
            int chunkIndex,
            String content,
            List<String> paths,
            Double vectorScore,
            Double rerankScore) {

        public Hit {
            paths = paths == null ? List.of() : List.copyOf(paths);
        }
    }
}
