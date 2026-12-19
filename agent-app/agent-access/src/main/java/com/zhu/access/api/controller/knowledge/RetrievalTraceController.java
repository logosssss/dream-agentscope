package com.zhu.access.api.controller.knowledge;

import com.zhu.access.application.auth.gate.AccessAccountGate;
import com.zhu.access.application.knowledge.RetrievalTraceRecorder;
import com.zhu.common.context.TenantContext;
import com.zhu.common.context.UserContext;
import com.zhu.common.dto.ApiResult;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识检索详情的回读入口：/rag 打开历史会话时按 sessionId 拉取，再按 runId 挂回各条回答。
 * 只读本人本租户的记录；实时展示不依赖这里。
 */
@RestController
public class RetrievalTraceController {

    private final RetrievalTraceRecorder traces;

    private final AccessAccountGate accounts;

    public RetrievalTraceController(RetrievalTraceRecorder traces, AccessAccountGate accounts) {
        this.traces = traces;
        this.accounts = accounts;
    }

    /** 本人某会话的检索详情列表（按发生顺序；可能跨多轮，每条带 runId 与 callNo）。 */
    @GetMapping("/api/kb/retrievals")
    public ApiResult<List<KnowledgeRetrievalDetail>> list(@RequestParam("sessionId") String sessionId) {
        accounts.requireActive();
        if (sessionId == null || sessionId.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "sessionId is required");
        }
        String tenantId = TenantContext.get() == null ? "" : TenantContext.get();
        return ApiResult.ok(traces.listBySession(tenantId, UserContext.get(), sessionId));
    }
}
