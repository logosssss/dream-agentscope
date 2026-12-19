package com.zhu.runtime.domain.knowledge;

import com.zhu.state.api.knowledge.KnowledgeChunkItem;

/**
 * 重排后的一个切块与它的 rerank 分数。
 *
 * @param chunk 切块
 * @param score 重排相关性分数（0~1，越大越相关）；未重排/降级回退时为 null
 */
public record RerankedChunk(KnowledgeChunkItem chunk, Double score) {
}
