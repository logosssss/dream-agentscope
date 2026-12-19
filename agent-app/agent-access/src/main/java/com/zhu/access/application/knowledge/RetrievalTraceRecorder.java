package com.zhu.access.application.knowledge;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.access.infrastructure.persistence.entity.retrieval.KbRetrievalTrace;
import com.zhu.common.util.UtcTimes;
import com.zhu.runtime.api.agent.AgentStreamEvent;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * 知识检索详情的接入层收口：把流里的 {@code knowledge_retrieval} 事件落库，历史会话可按 sessionId 回读。
 * 事件与落库都不改变原有聊天事件；解析或写库失败只记短日志，不影响对话。
 */
@Service
public class RetrievalTraceRecorder {

    private static final Logger log = Logger.getLogger(RetrievalTraceRecorder.class.getName());

    private static final ObjectMapper JSON = new ObjectMapper();

    private final RetrievalTraceStore traces;

    public RetrievalTraceRecorder(RetrievalTraceStore traces) {
        this.traces = traces;
    }

    /** 侧听流里的检索详情并落库；其他事件原样通过。 */
    public Flux<AgentStreamEvent> capture(Flux<AgentStreamEvent> events, String tenantId, String userId) {
        if (events == null) {
            return Flux.empty();
        }
        return events.doOnNext(event -> record(event, tenantId, userId));
    }

    /** 从一条流事件记录；不是 knowledge_retrieval 时忽略。 */
    public void record(AgentStreamEvent event, String tenantId, String userId) {
        if (event == null || !AgentStreamEvent.KNOWLEDGE_RETRIEVAL.equals(event.type())) {
            return;
        }
        try {
            record(JSON.readValue(event.text(), KnowledgeRetrievalDetail.class), tenantId, userId);
        } catch (Exception ex) {
            log.warning("retrieval trace parse failed");
        }
    }

    /** 直接把一次检索详情落库（事件解析后与评测采集都走这里）。 */
    public void record(KnowledgeRetrievalDetail detail, String tenantId, String userId) {
        if (detail == null || blank(detail.runId()) || blank(detail.sessionId()) || blank(userId)) {
            return;
        }
        try {
            KbRetrievalTrace row = new KbRetrievalTrace();
            row.setRunId(detail.runId());
            row.setSessionId(detail.sessionId());
            row.setTenantId(tenantId == null ? "" : tenantId);
            row.setUserId(userId);
            row.setAgentId(detail.agentId() == null ? "" : detail.agentId());
            row.setCallNo(detail.callNo());
            row.setQueryText(truncate(detail.query(), 1024));
            row.setDegraded(detail.degraded() ? 1 : 0);
            row.setElapsedMs(detail.elapsedMs());
            row.setHitCount(detail.hits().size());
            row.setHitsJson(JSON.writeValueAsString(detail.hits()));
            row.setCreatedAt(UtcTimes.now().truncatedTo(ChronoUnit.MILLIS));
            traces.append(row);
        } catch (Exception ex) {
            log.warning("retrieval trace record failed");
        }
    }

    /** 本人某会话的全部检索详情，按发生顺序；别人或没有时为空列表。 */
    public List<KnowledgeRetrievalDetail> listBySession(String tenantId, String userId, String sessionId) {
        if (blank(userId) || blank(sessionId)) {
            return List.of();
        }
        List<KbRetrievalTrace> rows = traces.listBySession(tenantId == null ? "" : tenantId, userId, sessionId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<KnowledgeRetrievalDetail> out = new ArrayList<>(rows.size());
        for (KbRetrievalTrace row : rows) {
            try {
                List<KnowledgeRetrievalDetail.Hit> hits = JSON.readValue(
                        row.getHitsJson() == null ? "[]" : row.getHitsJson(),
                        new TypeReference<List<KnowledgeRetrievalDetail.Hit>>() { });
                out.add(new KnowledgeRetrievalDetail(
                        row.getRunId(),
                        row.getSessionId(),
                        row.getAgentId(),
                        row.getCallNo() == null ? 0 : row.getCallNo(),
                        row.getQueryText(),
                        row.getDegraded() != null && row.getDegraded() != 0,
                        row.getElapsedMs() == null ? 0 : row.getElapsedMs(),
                        hits));
            } catch (Exception ex) {
                log.warning("retrieval trace read failed");
            }
        }
        return out;
    }

    /** 数据删除：按会话清。 */
    public void deleteSession(String tenantId, String sessionId) {
        traces.deleteBySession(tenantId, sessionId);
    }

    /** 数据删除：按所有者清。 */
    public void deleteOwner(String tenantId, String userId) {
        traces.deleteByOwner(tenantId, userId);
    }

    private static String truncate(String text, int limit) {
        if (text == null) {
            return "";
        }
        return text.length() <= limit ? text : text.substring(0, limit);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
