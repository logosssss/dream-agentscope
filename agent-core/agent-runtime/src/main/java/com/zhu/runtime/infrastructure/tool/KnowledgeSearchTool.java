package com.zhu.runtime.infrastructure.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import com.zhu.runtime.domain.CallIdentity;
import com.zhu.runtime.domain.TextEmbedder;
import com.zhu.runtime.domain.TurnSignals;
import com.zhu.runtime.domain.knowledge.ChunkReranker;
import com.zhu.runtime.domain.knowledge.HybridChunkMerger;
import com.zhu.runtime.domain.knowledge.RerankedChunk;
import com.zhu.semantic.contract.tool.ProductTool;
import com.zhu.state.api.knowledge.KnowledgeChunkItem;
import com.zhu.state.api.knowledge.KnowledgeRepository;
import com.zhu.vector.api.VectorHit;
import com.zhu.vector.api.VectorQuery;
import com.zhu.vector.api.VectorStore;
import com.zhu.vector.infrastructure.MilvusCollections;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Agentic 知识检索。身份只从 RuntimeContext 取，不用 ThreadLocal。
 * Hybrid：向量优先，FULLTEXT ngram 补缺，合并最多 20 条后再 Rerank 到 5。
 * 向量失败时降级纯全文；Rerank 失败退回 Hybrid 原序。只回 SUCCESS 文档上的切块。
 *
 * <p>每次调用还会把详情（查询词、降级、耗时、命中与命中路径、向量相似度、rerank 分数）
 * 发布成 {@code knowledge_retrieval} 流事件；前端实时展示，接入层在消费事件时落库供历史回放，
 * 评测运行时直接消费同一事件算检索指标。
 */
@Component
public class KnowledgeSearchTool implements ProductTool {

    private static final Logger log = Logger.getLogger(KnowledgeSearchTool.class.getName());

    private static final ObjectMapper JSON = new ObjectMapper();

    public static final String TOOL_ID = "knowledge_search";

    private static final int TOP_K = 5;
    /** 单路召回与 Hybrid 合并上限；Rerank 后再截到 TOP_K。 */
    private static final int CANDIDATE_LIMIT = 20;

    private final VectorStore vectors;

    private final KnowledgeRepository knowledge;

    private final TextEmbedder embedder;

    private final ChunkReranker reranker;

    /** 与索引写入同一集合，须跟 agentscope.milvus.collection / 启动 ensure 一致。 */
    private final String knowledgeCollection;

    /**
     * @param vectors   向量近邻；失败时本工具降级全文
     * @param knowledge 回表 SUCCESS 切块与 FULLTEXT
     * @param embedder  查询嵌入；维度不符时视为向量路空
     * @param reranker  Hybrid 之后重排；失败时原序截断
     */
    public KnowledgeSearchTool(
            VectorStore vectors,
            KnowledgeRepository knowledge,
            TextEmbedder embedder,
            ChunkReranker reranker,
            @Value("${agentscope.milvus.collection:knowledge}") String knowledgeCollection) {
        this.vectors = vectors;
        this.knowledge = knowledge;
        this.embedder = embedder;
        this.reranker = reranker;
        this.knowledgeCollection = MilvusCollections.resolveKnowledge(knowledgeCollection);
    }

    @Override
    public String toolId() {
        return TOOL_ID;
    }

    @Override
    public Object target() {
        return this;
    }

    /**
     * Hybrid 检索后格式化摘录。嵌入或向量失败不抛给模型线程，改走全文。
     * RuntimeContext 由框架注入，不要加 @ToolParam。
     */
    @Tool(
            name = TOOL_ID,
            description = "当需要查找当前用户专有知识、文档或规范时使用。输入是检索问题。")
    public String search(
            @ToolParam(name = "query", description = "检索问题") String query, RuntimeContext ctx) {
        long started = System.currentTimeMillis();
        try {
            String userId = ctx == null ? null : ctx.getUserId();
            Object agentRaw = ctx == null ? null : ctx.get("agentId");
            String agentId = agentRaw == null ? null : agentRaw.toString();
            Object tenantRaw = ctx == null ? null : ctx.get("tenantId");
            String tenantId = tenantRaw == null ? "" : tenantRaw.toString();
            if (userId == null || userId.isBlank() || agentId == null || agentId.isBlank()) {
                return "未找到相关知识。";
            }
            String q = query == null ? "" : query.trim();
            if (q.isEmpty()) {
                return "未找到相关知识。";
            }
            VectorResult vector = loadVectorChunks(tenantId, userId, agentId, q);
            List<KnowledgeChunkItem> fulltextChunks =
                    knowledge.searchSuccessByFulltext(tenantId, userId, agentId, q, CANDIDATE_LIMIT);
            List<KnowledgeChunkItem> merged =
                    HybridChunkMerger.merge(vector.chunks, fulltextChunks, CANDIDATE_LIMIT);
            List<RerankedChunk> ranked = rerankWithScores(q, merged);
            Set<String> fulltextIds = idsOf(fulltextChunks);
            List<KnowledgeRetrievalDetail.Hit> hits = hits(ranked, vector.scores, fulltextIds);
            publish(ctx, agentId, q, vector.degraded, System.currentTimeMillis() - started, hits);
            if (ranked.isEmpty()) {
                return "未找到相关知识。";
            }
            return format(ranked);
        } catch (RuntimeException ex) {
            log.warning("knowledge search failed");
            return "未找到相关知识。";
        }
    }

    /**
     * 优先用带分数的重排；只实现了旧 {@code rerank} 的替身/实现回退到旧接口（分数为空）。
     */
    private List<RerankedChunk> rerankWithScores(String query, List<KnowledgeChunkItem> candidates) {
        List<RerankedChunk> scored = reranker.rerankScored(query, candidates, TOP_K);
        if (scored != null && !scored.isEmpty()) {
            return scored;
        }
        List<KnowledgeChunkItem> fallback = reranker.rerank(query, candidates, TOP_K);
        if (fallback == null || fallback.isEmpty()) {
            return List.of();
        }
        List<RerankedChunk> out = new ArrayList<>(fallback.size());
        for (KnowledgeChunkItem chunk : fallback) {
            if (chunk != null) {
                out.add(new RerankedChunk(chunk, null));
            }
        }
        return out;
    }

    /** 发布本次检索详情；没有共享信号（例如非流式入口）时只返回结果，不发事件。 */
    private static void publish(
            RuntimeContext ctx,
            String agentId,
            String query,
            boolean degraded,
            long elapsedMs,
            List<KnowledgeRetrievalDetail.Hit> hits) {
        if (ctx == null) {
            return;
        }
        TurnSignals signals = ctx.get(TurnSignals.class);
        if (signals == null) {
            return;
        }
        CallIdentity identity = CallIdentity.from(ctx);
        int callNo = signals.nextRetrievalCallNo();
        KnowledgeRetrievalDetail detail = new KnowledgeRetrievalDetail(
                identity.runId(), identity.sessionId(), agentId, callNo, query, degraded, elapsedMs, hits);
        try {
            signals.publishRetrieval(new AgentStreamEvent(
                    AgentStreamEvent.KNOWLEDGE_RETRIEVAL, JSON.writeValueAsString(detail)));
        } catch (JsonProcessingException ex) {
            log.warning("knowledge retrieval detail serialize failed");
        }
    }

    private static List<KnowledgeRetrievalDetail.Hit> hits(
            List<RerankedChunk> ranked, Map<String, Double> vectorScores, Set<String> fulltextIds) {
        List<KnowledgeRetrievalDetail.Hit> out = new ArrayList<>(ranked.size());
        int rank = 0;
        for (RerankedChunk item : ranked) {
            if (item == null || item.chunk() == null) {
                continue;
            }
            KnowledgeChunkItem chunk = item.chunk();
            List<String> paths = new ArrayList<>(2);
            Double vectorScore = vectorScores.get(chunk.id());
            if (vectorScore != null) {
                paths.add("vector");
            }
            if (fulltextIds.contains(chunk.id())) {
                paths.add("fulltext");
            }
            out.add(new KnowledgeRetrievalDetail.Hit(
                    ++rank,
                    chunk.id(),
                    chunk.kbId(),
                    chunk.docId(),
                    chunk.version(),
                    chunk.titleHint(),
                    chunk.chunkIndex(),
                    chunk.content(),
                    paths,
                    vectorScore,
                    item.score()));
        }
        return out;
    }

    private static Set<String> idsOf(List<KnowledgeChunkItem> chunks) {
        Set<String> ids = new LinkedHashSet<>();
        if (chunks != null) {
            for (KnowledgeChunkItem chunk : chunks) {
                if (chunk != null && chunk.id() != null) {
                    ids.add(chunk.id());
                }
            }
        }
        return ids;
    }

    /** 一次向量路的结果：回表切块、按切块 id 的向量相似度、是否降级。 */
    private record VectorResult(List<KnowledgeChunkItem> chunks, Map<String, Double> scores, boolean degraded) {
    }

    /**
     * 嵌入 + 近邻 + 回表。嵌入不可用或任一步失败返回空列表并标记降级，由全文路兜底。
     */
    private VectorResult loadVectorChunks(String tenantId, String userId, String agentId, String query) {
        try {
            float[] vector = embedder.embed(query);
            if (vector == null || vector.length != MilvusCollections.DEFAULT_DIMENSIONS) {
                return new VectorResult(List.of(), Map.of(), true);
            }
            List<VectorHit> hits = vectors.search(new VectorQuery(
                    knowledgeCollection, vector, "", userId, agentId, CANDIDATE_LIMIT));
            Map<String, Double> scores = new LinkedHashMap<>();
            List<String> ids = new ArrayList<>();
            if (hits != null) {
                for (VectorHit hit : hits) {
                    if (hit != null && hit.id() != null && !hit.id().isBlank()) {
                        ids.add(hit.id());
                        scores.putIfAbsent(hit.id(), (double) hit.score());
                    }
                }
            }
            if (ids.isEmpty()) {
                return new VectorResult(List.of(), Map.of(), false);
            }
            List<KnowledgeChunkItem> chunks = knowledge.findSuccessChunksByIds(tenantId, userId, agentId, ids);
            return new VectorResult(chunks == null ? List.of() : chunks, scores, false);
        } catch (RuntimeException ex) {
            log.warning("knowledge search vector failed, degrade to fulltext");
            return new VectorResult(List.of(), Map.of(), true);
        }
    }

    /** 按来源标题拼摘录；空内容跳过。 */
    private static String format(List<RerankedChunk> ranked) {
        StringBuilder out = new StringBuilder();
        for (RerankedChunk item : ranked) {
            if (item == null || item.chunk() == null) {
                continue;
            }
            KnowledgeChunkItem chunk = item.chunk();
            if (chunk.content() == null || chunk.content().isBlank()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append("\n\n---\n\n");
            }
            String title = chunk.titleHint() == null || chunk.titleHint().isBlank()
                    ? chunk.docId()
                    : chunk.titleHint();
            out.append("【来源：").append(title).append("】\n").append(chunk.content());
        }
        return out.isEmpty() ? "未找到相关知识。" : out.toString();
    }
}
