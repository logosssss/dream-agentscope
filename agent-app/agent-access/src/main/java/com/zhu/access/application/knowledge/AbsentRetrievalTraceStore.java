package com.zhu.access.application.knowledge;

import com.zhu.access.infrastructure.persistence.entity.retrieval.KbRetrievalTrace;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * MySQL 关闭时的空实现。不把检索详情改记到内存。
 */
@Service
@ConditionalOnProperty(
        name = "agentscope.distributed.mysql.enabled",
        havingValue = "false",
        matchIfMissing = true)
public class AbsentRetrievalTraceStore implements RetrievalTraceStore {

    @Override
    public void append(KbRetrievalTrace row) {
    }

    @Override
    public List<KbRetrievalTrace> listBySession(String tenantId, String userId, String sessionId) {
        return List.of();
    }

    @Override
    public void deleteByOwner(String tenantId, String userId) {
    }

    @Override
    public void deleteBySession(String tenantId, String sessionId) {
    }
}
