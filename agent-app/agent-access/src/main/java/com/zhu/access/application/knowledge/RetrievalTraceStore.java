package com.zhu.access.application.knowledge;

import com.zhu.access.infrastructure.persistence.entity.retrieval.KbRetrievalTrace;
import java.util.List;

/**
 * 知识检索详情的存放处。MySQL 打开时写真表；关闭时是空实现。
 */
public interface RetrievalTraceStore {

    /** 追加一次 knowledge_search 的详情。 */
    void append(KbRetrievalTrace row);

    /** 本人本租户某会话的全部检索详情，按时间与调用序号升序。 */
    List<KbRetrievalTrace> listBySession(String tenantId, String userId, String sessionId);

    /** 按租户 + 用户清理（数据删除用）；tenantId 为 null/空时按用户跨租户删。 */
    void deleteByOwner(String tenantId, String userId);

    /** 按会话清理（数据删除 SESSION 用）；tenantId 为空时不带租户条件。 */
    void deleteBySession(String tenantId, String sessionId);
}
