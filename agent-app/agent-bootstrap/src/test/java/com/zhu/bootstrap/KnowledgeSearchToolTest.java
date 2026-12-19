package com.zhu.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import com.zhu.runtime.domain.TextEmbedder;
import com.zhu.runtime.domain.TurnSignals;
import com.zhu.runtime.domain.knowledge.ChunkReranker;
import com.zhu.runtime.domain.knowledge.RerankedChunk;
import com.zhu.runtime.infrastructure.tool.KnowledgeSearchTool;
import com.zhu.state.api.knowledge.KnowledgeChunkItem;
import com.zhu.state.api.knowledge.KnowledgeRepository;
import com.zhu.vector.api.VectorHit;
import com.zhu.vector.api.VectorQuery;
import com.zhu.vector.api.VectorStore;
import com.zhu.vector.infrastructure.MilvusCollections;
import io.agentscope.core.agent.RuntimeContext;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Hybrid knowledge_search。不连 Milvus / MySQL。
 */
class KnowledgeSearchToolTest {

    /** 向量命中优先；全文补足未见过的块。 */
    @Test
    void hybridMergesVectorThenFulltext() {
        TextEmbedder embedder = mock(TextEmbedder.class);
        when(embedder.embed("请假")).thenReturn(new float[MilvusCollections.DEFAULT_DIMENSIONS]);
        VectorStore vectors = mock(VectorStore.class);
        when(vectors.search(any(VectorQuery.class))).thenReturn(List.of(new VectorHit("c1", 0.9f)));
        KnowledgeRepository knowledge = mock(KnowledgeRepository.class);
        when(knowledge.findSuccessChunksByIds(eq("t1"), eq("u1"), eq("a1"), eq(List.of("c1"))))
                .thenReturn(List.of(chunk("c1", "向量命中正文")));
        when(knowledge.searchSuccessByFulltext(eq("t1"), eq("u1"), eq("a1"), eq("请假"), anyInt()))
                .thenReturn(List.of(chunk("c1", "全文重复"), chunk("c2", "全文补缺")));

        KnowledgeSearchTool tool =
                new KnowledgeSearchTool(vectors, knowledge, embedder, passthroughReranker(), "knowledge");
        String out = tool.search("请假", context());

        assertThat(out).contains("向量命中正文").contains("全文补缺").doesNotContain("全文重复");
    }

    /** 嵌入失败时降级纯全文，仍能返回命中。 */
    @Test
    void degradesToFulltextWhenEmbedFails() {
        TextEmbedder embedder = mock(TextEmbedder.class);
        when(embedder.embed("制度")).thenThrow(new IllegalStateException("no key"));
        KnowledgeRepository knowledge = mock(KnowledgeRepository.class);
        when(knowledge.searchSuccessByFulltext(eq("t1"), eq("u1"), eq("a1"), eq("制度"), anyInt()))
                .thenReturn(List.of(chunk("c9", "制度全文")));
        when(knowledge.findSuccessChunksByIds(any(), any(), any(), anyList())).thenReturn(List.of());

        KnowledgeSearchTool tool = new KnowledgeSearchTool(
                mock(VectorStore.class), knowledge, embedder, passthroughReranker(), "knowledge");
        String out = tool.search("制度", context());

        assertThat(out).contains("制度全文");
    }

    /** 身份或查询缺失时友好空结果。 */
    @Test
    void blankQueryOrIdentityReturnsFriendlyEmpty() {
        KnowledgeSearchTool tool = new KnowledgeSearchTool(
                mock(VectorStore.class),
                mock(KnowledgeRepository.class),
                mock(TextEmbedder.class),
                passthroughReranker(),
                "knowledge");
        assertThat(tool.search("  ", context())).isEqualTo("未找到相关知识。");
        assertThat(tool.search("q", RuntimeContext.builder().userId("u1").sessionId("s1").build()))
                .isEqualTo("未找到相关知识。");
    }

    /** 每次检索把详情发成流事件：带向量相似度、rerank 分数、命中路径与身份/序号。 */
    @Test
    void emitsRetrievalDetailWithScoresAndPaths() throws Exception {
        TextEmbedder embedder = mock(TextEmbedder.class);
        when(embedder.embed("请假")).thenReturn(new float[MilvusCollections.DEFAULT_DIMENSIONS]);
        VectorStore vectors = mock(VectorStore.class);
        when(vectors.search(any(VectorQuery.class))).thenReturn(List.of(new VectorHit("c1", 0.8f)));
        KnowledgeRepository knowledge = mock(KnowledgeRepository.class);
        when(knowledge.findSuccessChunksByIds(eq("t1"), eq("u1"), eq("a1"), eq(List.of("c1"))))
                .thenReturn(List.of(chunk("c1", "向量命中正文")));
        when(knowledge.searchSuccessByFulltext(eq("t1"), eq("u1"), eq("a1"), eq("请假"), anyInt()))
                .thenReturn(List.of(chunk("c2", "全文补缺正文")));
        ChunkReranker reranker = mock(ChunkReranker.class);
        when(reranker.rerankScored(anyString(), anyList(), anyInt())).thenAnswer(invocation -> {
            List<KnowledgeChunkItem> candidates = invocation.getArgument(1);
            return List.of(new RerankedChunk(candidates.get(1), 0.91), new RerankedChunk(candidates.get(0), 0.42));
        });
        KnowledgeSearchTool tool =
                new KnowledgeSearchTool(vectors, knowledge, embedder, reranker, "knowledge");
        TurnSignals signals = new TurnSignals();
        RuntimeContext ctx = RuntimeContext.builder()
                .userId("u1")
                .sessionId("s1")
                .put("tenantId", "t1")
                .put("agentId", "a1")
                .put("runId", "r1")
                .put(TurnSignals.class, signals)
                .build();

        String out = tool.search("请假", ctx);
        assertThat(out).contains("向量命中正文").contains("全文补缺正文");
        AgentStreamEvent event = signals.retrievalEvents().next().block();
        assertThat(event).isNotNull();
        assertThat(event.type()).isEqualTo(AgentStreamEvent.KNOWLEDGE_RETRIEVAL);
        KnowledgeRetrievalDetail detail =
                new ObjectMapper().readValue(event.text(), KnowledgeRetrievalDetail.class);
        assertThat(detail.runId()).isEqualTo("r1");
        assertThat(detail.sessionId()).isEqualTo("s1");
        assertThat(detail.agentId()).isEqualTo("a1");
        assertThat(detail.callNo()).isEqualTo(1);
        assertThat(detail.query()).isEqualTo("请假");
        assertThat(detail.degraded()).isFalse();
        assertThat(detail.hits()).hasSize(2);
        KnowledgeRetrievalDetail.Hit first = detail.hits().get(0);
        assertThat(first.rank()).isEqualTo(1);
        assertThat(first.content()).isEqualTo("全文补缺正文");
        assertThat(first.vectorScore()).isNull();
        assertThat(first.rerankScore()).isEqualTo(0.91);
        assertThat(first.paths()).containsExactly("fulltext");
        KnowledgeRetrievalDetail.Hit second = detail.hits().get(1);
        assertThat(second.rank()).isEqualTo(2);
        // VectorHit.score 是 float，转 double 后有单精度尾差。
        assertThat(second.vectorScore()).isCloseTo(0.8, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(second.rerankScore()).isEqualTo(0.42);
        assertThat(second.paths()).containsExactly("vector");
    }

    /** 向量路失败时事件标记降级，命中只剩全文路径且没有向量/rerank 分数。 */
    @Test
    void emitsDegradedRetrievalDetailWhenVectorFails() throws Exception {
        TextEmbedder embedder = mock(TextEmbedder.class);
        when(embedder.embed("制度")).thenThrow(new IllegalStateException("no key"));
        KnowledgeRepository knowledge = mock(KnowledgeRepository.class);
        when(knowledge.searchSuccessByFulltext(eq("t1"), eq("u1"), eq("a1"), eq("制度"), anyInt()))
                .thenReturn(List.of(chunk("c9", "制度全文")));
        KnowledgeSearchTool tool = new KnowledgeSearchTool(
                mock(VectorStore.class), knowledge, embedder, passthroughReranker(), "knowledge");
        TurnSignals signals = new TurnSignals();
        RuntimeContext ctx = RuntimeContext.builder()
                .userId("u1")
                .sessionId("s1")
                .put("tenantId", "t1")
                .put("agentId", "a1")
                .put("runId", "r2")
                .put(TurnSignals.class, signals)
                .build();

        tool.search("制度", ctx);
        AgentStreamEvent event = signals.retrievalEvents().next().block();
        KnowledgeRetrievalDetail detail =
                new ObjectMapper().readValue(event.text(), KnowledgeRetrievalDetail.class);
        assertThat(detail.degraded()).isTrue();
        assertThat(detail.hits()).hasSize(1);
        assertThat(detail.hits().get(0).paths()).containsExactly("fulltext");
        assertThat(detail.hits().get(0).vectorScore()).isNull();
        assertThat(detail.hits().get(0).rerankScore()).isNull();
    }

    /** 单测里 Rerank 保持传入顺序并截到 topK，专注 Hybrid 接线。 */
    private static ChunkReranker passthroughReranker() {
        ChunkReranker reranker = mock(ChunkReranker.class);
        when(reranker.rerank(anyString(), anyList(), anyInt())).thenAnswer(invocation -> {
            List<KnowledgeChunkItem> candidates = invocation.getArgument(1);
            int topK = invocation.getArgument(2);
            if (candidates == null || candidates.isEmpty() || topK < 1) {
                return List.of();
            }
            List<KnowledgeChunkItem> out = new ArrayList<>();
            for (KnowledgeChunkItem chunk : candidates) {
                if (chunk == null) {
                    continue;
                }
                out.add(chunk);
                if (out.size() >= topK) {
                    break;
                }
            }
            return out;
        });
        return reranker;
    }

    private static RuntimeContext context() {
        return RuntimeContext.builder()
                .userId("u1")
                .sessionId("s1")
                .put("tenantId", "t1")
                .put("agentId", "a1")
                .build();
    }

    private static KnowledgeChunkItem chunk(String id, String content) {
        return new KnowledgeChunkItem(id, "kb", "doc", 1, "制度", content, 0);
    }
}
