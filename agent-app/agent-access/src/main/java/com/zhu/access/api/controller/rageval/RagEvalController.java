package com.zhu.access.api.controller.rageval;

import com.zhu.access.api.dto.rageval.RagEvalModels.CaseRequest;
import com.zhu.access.api.dto.rageval.RagEvalModels.CaseView;
import com.zhu.access.api.dto.rageval.RagEvalModels.DatasetRequest;
import com.zhu.access.api.dto.rageval.RagEvalModels.DatasetView;
import com.zhu.access.api.dto.rageval.RagEvalModels.OverrideRequest;
import com.zhu.access.api.dto.rageval.RagEvalModels.RunDetail;
import com.zhu.access.api.dto.rageval.RagEvalModels.RunSummary;
import com.zhu.access.api.dto.rageval.RagEvalModels.StartRequest;
import com.zhu.access.application.auth.gate.AccessAccountGate;
import com.zhu.access.application.rageval.RagEvalService;
import com.zhu.common.context.TenantContext;
import com.zhu.common.context.UserContext;
import com.zhu.common.dto.ApiResult;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户端 RAG 评测入口（/eval 页面）：数据集与用例 CRUD、发起评测（后台跑）、运行列表/详情、人工改判。
 * 身份只来自登录会话；每条读写都按 tenant + user 归属。
 */
@RestController
public class RagEvalController {

    private final RagEvalService evals;

    private final AccessAccountGate accounts;

    public RagEvalController(RagEvalService evals, AccessAccountGate accounts) {
        this.evals = evals;
        this.accounts = accounts;
    }

    // ---------------------------------------------------------------- datasets

    @GetMapping("/api/rag-eval/datasets")
    public ApiResult<List<DatasetView>> listDatasets() {
        accounts.requireActive();
        return ApiResult.ok(evals.listDatasets(TenantContext.get(), UserContext.get()));
    }

    @PostMapping("/api/rag-eval/datasets")
    public ApiResult<DatasetView> createDataset(@RequestBody(required = false) DatasetRequest request) {
        accounts.requireActive();
        return ApiResult.ok(evals.createDataset(TenantContext.get(), UserContext.get(), request));
    }

    @PutMapping("/api/rag-eval/datasets/{datasetId}")
    public ApiResult<DatasetView> updateDataset(
            @PathVariable String datasetId, @RequestBody(required = false) DatasetRequest request) {
        accounts.requireActive();
        return ApiResult.ok(evals.updateDataset(TenantContext.get(), UserContext.get(), datasetId, request));
    }

    @DeleteMapping("/api/rag-eval/datasets/{datasetId}")
    public ApiResult<Void> deleteDataset(@PathVariable String datasetId) {
        accounts.requireActive();
        evals.deleteDataset(TenantContext.get(), UserContext.get(), datasetId);
        return ApiResult.ok(null);
    }

    // ------------------------------------------------------------------- cases

    @GetMapping("/api/rag-eval/datasets/{datasetId}/cases")
    public ApiResult<List<CaseView>> listCases(@PathVariable String datasetId) {
        accounts.requireActive();
        return ApiResult.ok(evals.listCases(TenantContext.get(), UserContext.get(), datasetId));
    }

    @PostMapping("/api/rag-eval/datasets/{datasetId}/cases")
    public ApiResult<CaseView> addCase(
            @PathVariable String datasetId, @RequestBody(required = false) CaseRequest request) {
        accounts.requireActive();
        return ApiResult.ok(evals.addCase(TenantContext.get(), UserContext.get(), datasetId, request));
    }

    @PutMapping("/api/rag-eval/cases/{caseId}")
    public ApiResult<CaseView> updateCase(
            @PathVariable String caseId, @RequestBody(required = false) CaseRequest request) {
        accounts.requireActive();
        return ApiResult.ok(evals.updateCase(TenantContext.get(), UserContext.get(), caseId, request));
    }

    @DeleteMapping("/api/rag-eval/cases/{caseId}")
    public ApiResult<Void> deleteCase(@PathVariable String caseId) {
        accounts.requireActive();
        evals.deleteCase(TenantContext.get(), UserContext.get(), caseId);
        return ApiResult.ok(null);
    }

    // -------------------------------------------------------------------- runs

    @PostMapping("/api/rag-eval/runs")
    public ApiResult<RunSummary> start(@RequestBody(required = false) StartRequest request) {
        accounts.requireActive();
        return ApiResult.ok(evals.start(TenantContext.get(), UserContext.get(), request));
    }

    @GetMapping("/api/rag-eval/runs")
    public ApiResult<List<RunSummary>> listRuns() {
        accounts.requireActive();
        return ApiResult.ok(evals.listRuns(TenantContext.get(), UserContext.get()));
    }

    @GetMapping("/api/rag-eval/runs/{evalRunId}")
    public ApiResult<RunDetail> runDetail(@PathVariable String evalRunId) {
        accounts.requireActive();
        return ApiResult.ok(evals.runDetail(TenantContext.get(), UserContext.get(), evalRunId));
    }

    @PutMapping("/api/rag-eval/runs/{evalRunId}/items/{itemId}/override")
    public ApiResult<RunDetail> override(
            @PathVariable String evalRunId,
            @PathVariable String itemId,
            @RequestBody(required = false) OverrideRequest request) {
        accounts.requireActive();
        Boolean passed = request == null ? null : request.passed();
        return ApiResult.ok(evals.override(TenantContext.get(), UserContext.get(), evalRunId, itemId, passed));
    }
}
