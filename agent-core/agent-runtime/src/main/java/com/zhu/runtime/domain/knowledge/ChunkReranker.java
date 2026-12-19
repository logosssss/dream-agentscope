package com.zhu.runtime.domain.knowledge;

import com.zhu.state.api.knowledge.KnowledgeChunkItem;
import java.util.ArrayList;
import java.util.List;

/**
 * 运行层：Hybrid 召回后的重排缝。不连向量库。
 * 失败时应退回原顺序截断，不抛给模型线程。
 */
public interface ChunkReranker {

    /**
     * 按与 query 的相关性重排，再截到 topK。
     * candidates 为空或 query 空白时按原顺序截断。
     */
    List<KnowledgeChunkItem> rerank(String query, List<KnowledgeChunkItem> candidates, int topK);

    /**
     * 带分数的重排（检索详情展示用）。默认把旧实现的结果包成无分；
     * 能拿到相关性分数的实现（如百炼 rerank）覆盖它。
     */
    default List<RerankedChunk> rerankScored(String query, List<KnowledgeChunkItem> candidates, int topK) {
        List<KnowledgeChunkItem> ranked = rerank(query, candidates, topK);
        if (ranked == null || ranked.isEmpty()) {
            return List.of();
        }
        List<RerankedChunk> out = new ArrayList<>(ranked.size());
        for (KnowledgeChunkItem chunk : ranked) {
            if (chunk != null) {
                out.add(new RerankedChunk(chunk, null));
            }
        }
        return out;
    }
}
