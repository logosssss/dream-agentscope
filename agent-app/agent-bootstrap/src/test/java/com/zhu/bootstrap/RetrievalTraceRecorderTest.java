package com.zhu.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.access.application.knowledge.RetrievalTraceRecorder;
import com.zhu.access.application.knowledge.RetrievalTraceStore;
import com.zhu.access.infrastructure.persistence.entity.retrieval.KbRetrievalTrace;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 检索详情的接入层收口：事件 → 落库 → 按本人会话回读。用内存 Store，不连 MySQL。
 */
class RetrievalTraceRecorderTest {

    @Test
    void recordsRetrievalEventsAndReadsThemBackByOwnerSession() throws Exception {
        MemoryStore store = new MemoryStore();
        RetrievalTraceRecorder recorder = new RetrievalTraceRecorder(store);
        KnowledgeRetrievalDetail detail = new KnowledgeRetrievalDetail(
                "r1", "s1", "rag-v1", 2, "请假流程", false, 42,
                List.of(new KnowledgeRetrievalDetail.Hit(
                        1, "c1", "kb1", "doc1", 3, "员工手册", 4, "年假需要提前申请。",
                        List.of("vector", "fulltext"), 0.83, 0.91)));
        String json = new ObjectMapper().writeValueAsString(detail);
        recorder.record(new AgentStreamEvent(AgentStreamEvent.KNOWLEDGE_RETRIEVAL, json), "t1", "u1");

        assertThat(store.rows).hasSize(1);
        KbRetrievalTrace row = store.rows.get(0);
        assertThat(row.getRunId()).isEqualTo("r1");
        assertThat(row.getSessionId()).isEqualTo("s1");
        assertThat(row.getTenantId()).isEqualTo("t1");
        assertThat(row.getUserId()).isEqualTo("u1");
        assertThat(row.getAgentId()).isEqualTo("rag-v1");
        assertThat(row.getCallNo()).isEqualTo(2);
        assertThat(row.getQueryText()).isEqualTo("请假流程");
        assertThat(row.getDegraded()).isZero();
        assertThat(row.getElapsedMs()).isEqualTo(42);
        assertThat(row.getHitCount()).isEqualTo(1);
        assertThat(row.getHitsJson()).contains("rerankScore").contains("doc1");

        List<KnowledgeRetrievalDetail> read = recorder.listBySession("t1", "u1", "s1");
        assertThat(read).hasSize(1);
        KnowledgeRetrievalDetail back = read.get(0);
        assertThat(back.runId()).isEqualTo("r1");
        assertThat(back.sessionId()).isEqualTo("s1");
        assertThat(back.agentId()).isEqualTo("rag-v1");
        assertThat(back.callNo()).isEqualTo(2);
        assertThat(back.query()).isEqualTo("请假流程");
        assertThat(back.degraded()).isFalse();
        assertThat(back.elapsedMs()).isEqualTo(42);
        assertThat(back.hits()).hasSize(1);
        KnowledgeRetrievalDetail.Hit hit = back.hits().get(0);
        assertThat(hit.docId()).isEqualTo("doc1");
        assertThat(hit.titleHint()).isEqualTo("员工手册");
        assertThat(hit.paths()).containsExactly("vector", "fulltext");
        assertThat(hit.vectorScore()).isEqualTo(0.83);
        assertThat(hit.rerankScore()).isEqualTo(0.91);

        // 别人 / 别的租户 / 别的会话都读不到。
        assertThat(recorder.listBySession("t1", "u2", "s1")).isEmpty();
        assertThat(recorder.listBySession("t2", "u1", "s1")).isEmpty();
        assertThat(recorder.listBySession("t1", "u1", "s2")).isEmpty();
    }

    @Test
    void capturePassesAllEventsThroughAndIgnoresMalformedRetrievalPayload() {
        MemoryStore store = new MemoryStore();
        RetrievalTraceRecorder recorder = new RetrievalTraceRecorder(store);
        List<AgentStreamEvent> events = List.of(
                new AgentStreamEvent(AgentStreamEvent.TEXT_BLOCK_DELTA, "你好"),
                new AgentStreamEvent(AgentStreamEvent.KNOWLEDGE_RETRIEVAL, "{not-json"),
                new AgentStreamEvent(AgentStreamEvent.AGENT_RESULT, "最终回答"));
        List<AgentStreamEvent> seen = recorder.capture(Flux.fromIterable(events), "t1", "u1")
                .collectList().block();
        assertThat(seen).containsExactlyElementsOf(events);
        assertThat(store.rows).isEmpty();
    }

    @Test
    void eventsWithoutIdentityAreSkipped() throws Exception {
        MemoryStore store = new MemoryStore();
        RetrievalTraceRecorder recorder = new RetrievalTraceRecorder(store);
        KnowledgeRetrievalDetail detail = new KnowledgeRetrievalDetail(
                "r1", "s1", "rag-v1", 1, "q", false, 1, List.of());
        recorder.record(detail, "t1", "");
        recorder.record(new KnowledgeRetrievalDetail(
                "", "s1", "rag-v1", 1, "q", false, 1, List.of()), "t1", "u1");
        recorder.record((AgentStreamEvent) null, "t1", "u1");
        assertThat(store.rows).isEmpty();
    }

    /** 内存版存储，只按 tenant + user + session 过滤与排序。 */
    static final class MemoryStore implements RetrievalTraceStore {
        final List<KbRetrievalTrace> rows = new ArrayList<>();

        @Override
        public void append(KbRetrievalTrace row) {
            rows.add(row);
        }

        @Override
        public List<KbRetrievalTrace> listBySession(String tenantId, String userId, String sessionId) {
            return rows.stream()
                    .filter(r -> (tenantId == null ? "" : tenantId).equals(r.getTenantId()))
                    .filter(r -> userId.equals(r.getUserId()))
                    .filter(r -> sessionId.equals(r.getSessionId()))
                    .sorted(Comparator.comparing(KbRetrievalTrace::getCallNo))
                    .toList();
        }

        @Override
        public void deleteByOwner(String tenantId, String userId) {
            rows.removeIf(r -> r.getUserId().equals(userId)
                    && (tenantId == null || tenantId.isBlank() || r.getTenantId().equals(tenantId)));
        }

        @Override
        public void deleteBySession(String tenantId, String sessionId) {
            rows.removeIf(r -> r.getSessionId().equals(sessionId)
                    && (tenantId == null || tenantId.isBlank() || r.getTenantId().equals(tenantId)));
        }
    }
}
