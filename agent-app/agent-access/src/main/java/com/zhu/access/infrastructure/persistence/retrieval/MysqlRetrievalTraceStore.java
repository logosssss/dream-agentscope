package com.zhu.access.infrastructure.persistence.retrieval;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.zhu.access.application.knowledge.RetrievalTraceStore;
import com.zhu.access.infrastructure.persistence.entity.retrieval.KbRetrievalTrace;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * MySQL 打开时的检索详情存储。查询一律带所有者条件，避免把别人的记录带出来。
 */
@Service
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class MysqlRetrievalTraceStore implements RetrievalTraceStore {

    private final KbRetrievalTraceMapper traces;

    public MysqlRetrievalTraceStore(KbRetrievalTraceMapper traces) {
        this.traces = traces;
    }

    @Override
    public void append(KbRetrievalTrace row) {
        if (row == null) {
            return;
        }
        traces.insert(row);
    }

    @Override
    public List<KbRetrievalTrace> listBySession(String tenantId, String userId, String sessionId) {
        List<KbRetrievalTrace> rows = traces.selectList(new QueryWrapper<KbRetrievalTrace>()
                .eq("tenant_id", tenantId == null ? "" : tenantId)
                .eq("user_id", userId)
                .eq("session_id", sessionId)
                .orderByAsc("created_at", "call_no"));
        return rows == null ? List.of() : rows;
    }

    @Override
    public void deleteByOwner(String tenantId, String userId) {
        QueryWrapper<KbRetrievalTrace> where = new QueryWrapper<KbRetrievalTrace>().eq("user_id", userId);
        if (tenantId != null && !tenantId.isBlank()) {
            where.eq("tenant_id", tenantId);
        }
        traces.delete(where);
    }

    @Override
    public void deleteBySession(String tenantId, String sessionId) {
        QueryWrapper<KbRetrievalTrace> where = new QueryWrapper<KbRetrievalTrace>().eq("session_id", sessionId);
        if (tenantId != null && !tenantId.isBlank()) {
            where.eq("tenant_id", tenantId);
        }
        traces.delete(where);
    }
}
