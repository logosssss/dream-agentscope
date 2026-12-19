package com.zhu.access.application.rageval;

import com.zhu.access.api.dto.rageval.RagEvalModels.CaseRequest;
import com.zhu.access.api.dto.rageval.RagEvalModels.CaseView;
import com.zhu.access.api.dto.rageval.RagEvalModels.DatasetRequest;
import com.zhu.access.api.dto.rageval.RagEvalModels.DatasetView;
import com.zhu.access.api.dto.rageval.RagEvalModels.ItemView;
import com.zhu.access.api.dto.rageval.RagEvalModels.RunDetail;
import com.zhu.access.api.dto.rageval.RagEvalModels.RunSummary;
import com.zhu.access.api.dto.rageval.RagEvalModels.StartRequest;
import com.zhu.access.application.chat.QuotaGate;
import com.zhu.access.application.knowledge.RetrievalTraceRecorder;
import com.zhu.access.infrastructure.persistence.rageval.RagEvalRepository;
import com.zhu.access.infrastructure.persistence.rageval.RagEvalRepository.ItemRow;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.common.util.Ids;
import com.zhu.common.util.UtcTimes;
import com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 用户端 RAG 评测用例：数据集 / 用例 CRUD、发起评测（后台跑）、运行列表与详情、人工改判。
 * 全部按登录用户的 tenant + user 归属访问；评测调用按现有额度口径计入（发起时查一次 rag-eval 额度）。
 */
@Service
public class RagEvalService {

    /** 单数据集最多用例数。 */
    public static final int MAX_CASES = 50;

    private final ObjectProvider<RagEvalRepository> repositories;
    private final RagEvalRunner runner;
    private final ObjectProvider<RetrievalTraceRecorder> traces;
    private final QuotaGate quota;

    public RagEvalService(
            ObjectProvider<RagEvalRepository> repositories,
            RagEvalRunner runner,
            ObjectProvider<RetrievalTraceRecorder> traces,
            QuotaGate quota) {
        this.repositories = repositories;
        this.runner = runner;
        this.traces = traces;
        this.quota = quota;
    }

    // ---------------------------------------------------------------- datasets

    public List<DatasetView> listDatasets(String tenantId, String userId) {
        return repo().listDatasets(tenant(tenantId), requireUser(userId));
    }

    public DatasetView createDataset(String tenantId, String userId, DatasetRequest request) {
        String user = requireUser(userId);
        String name = datasetName(request == null ? null : request.name());
        String description = description(request == null ? null : request.description());
        RagEvalRepository repo = repo();
        String datasetId = Ids.newId();
        repo.insertDataset(datasetId, tenant(tenantId), user, name, description, now());
        return repo.findDataset(datasetId, tenant(tenantId), user);
    }

    public DatasetView updateDataset(String tenantId, String userId, String datasetId, DatasetRequest request) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        DatasetView existing = repo.findDataset(requireId(datasetId, "datasetId"), tenant(tenantId), user);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval dataset not found");
        }
        String name = datasetName(request == null ? null : request.name());
        String description = description(request == null ? null : request.description());
        repo.updateDataset(existing.datasetId(), tenant(tenantId), user, name, description, now());
        return repo.findDataset(existing.datasetId(), tenant(tenantId), user);
    }

    public void deleteDataset(String tenantId, String userId, String datasetId) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        if (repo.findDataset(requireId(datasetId, "datasetId"), tenant(tenantId), user) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval dataset not found");
        }
        repo.deleteDataset(datasetId, tenant(tenantId), user);
    }

    // ------------------------------------------------------------------- cases

    public List<CaseView> listCases(String tenantId, String userId, String datasetId) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        DatasetView dataset = repo.findDataset(requireId(datasetId, "datasetId"), tenant(tenantId), user);
        if (dataset == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval dataset not found");
        }
        return repo.listCases(dataset.datasetId(), tenant(tenantId), user);
    }

    public CaseView addCase(String tenantId, String userId, String datasetId, CaseRequest request) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        DatasetView dataset = repo.findDataset(requireId(datasetId, "datasetId"), tenant(tenantId), user);
        if (dataset == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval dataset not found");
        }
        if (repo.countCases(dataset.datasetId(), tenant(tenantId), user) >= MAX_CASES) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "a dataset can contain at most " + MAX_CASES + " cases");
        }
        ValidCase valid = validateCase(request);
        String caseId = Ids.newId();
        int caseNo = repo.nextCaseNo(dataset.datasetId(), tenant(tenantId), user);
        repo.insertCase(caseId, dataset.datasetId(), tenant(tenantId), user, caseNo, valid.question,
                valid.expectedAnswer, valid.expectedDocIds, valid.category, now());
        return repo.findCase(caseId, tenant(tenantId), user);
    }

    public CaseView updateCase(String tenantId, String userId, String caseId, CaseRequest request) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        CaseView existing = repo.findCase(requireId(caseId, "caseId"), tenant(tenantId), user);
        if (existing == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval case not found");
        }
        ValidCase valid = validateCase(request);
        repo.updateCase(existing.caseId(), tenant(tenantId), user, valid.question, valid.expectedAnswer,
                valid.expectedDocIds, valid.category, now());
        return repo.findCase(existing.caseId(), tenant(tenantId), user);
    }

    public void deleteCase(String tenantId, String userId, String caseId) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        if (repo.findCase(requireId(caseId, "caseId"), tenant(tenantId), user) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval case not found");
        }
        repo.deleteCase(caseId, tenant(tenantId), user);
    }

    // -------------------------------------------------------------------- runs

    /** 发起评测：校验归属/用例数/并发运行/额度后建 run 与 pending 逐题，再交给后台执行。 */
    public synchronized RunSummary start(String tenantId, String userId, StartRequest request) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        String datasetId = requireId(request == null ? null : request.datasetId(), "datasetId");
        DatasetView dataset = repo.findDataset(datasetId, tenant(tenantId), user);
        if (dataset == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval dataset not found");
        }
        String model;
        try {
            model = DashScopeLlmJudgeClient.normalizeModel(request == null ? null : request.judgeModel());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "unsupported judge model");
        }
        List<CaseView> cases = repo.listCases(datasetId, tenant(tenantId), user);
        if (cases.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "dataset has no cases");
        }
        if (cases.size() > MAX_CASES) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "a dataset can contain at most " + MAX_CASES + " cases");
        }
        if (repo.hasActiveRun(tenant(tenantId), user)) {
            throw new BusinessException(ErrorCode.CONFLICT, "an evaluation run is already in progress");
        }
        // 计入现有额度：动作名 rag-eval，不传 requestId 避免把多题当重复提交；每次模型调用仍由用量记账累加 token/费用。
        quota.check(tenant(tenantId), user, "rag-eval", null);
        String evalRunId = Ids.newId();
        LocalDateTime now = now();
        repo.insertRun(evalRunId, datasetId, tenant(tenantId), user, model, cases.size(), now);
        int no = 0;
        for (CaseView item : cases) {
            no++;
            repo.insertItem(Ids.newId(), evalRunId, tenant(tenantId), user, item.caseId(), item.caseNo(),
                    item.question(), item.expectedAnswer(), item.expectedDocIds(), item.category(),
                    "rageval-" + evalRunId + "-" + no, now);
        }
        runner.submit(tenantId == null ? "" : tenantId, user, evalRunId);
        return repo.findRun(evalRunId, tenant(tenantId), user);
    }

    public List<RunSummary> listRuns(String tenantId, String userId) {
        return repo().listRuns(tenant(tenantId), requireUser(userId));
    }

    public RunDetail runDetail(String tenantId, String userId, String evalRunId) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        RunSummary run = repo.findRun(requireId(evalRunId, "evalRunId"), tenant(tenantId), user);
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval run not found");
        }
        RetrievalTraceRecorder recorder = traces.getIfAvailable();
        List<ItemView> items = new ArrayList<>();
        for (ItemRow row : repo.listItems(run.evalRunId(), tenant(tenantId), user)) {
            List<KnowledgeRetrievalDetail> retrievals = List.of();
            if (recorder != null && row.sessionId() != null && !row.sessionId().isBlank()) {
                retrievals = recorder.listBySession(tenant(tenantId), user, row.sessionId());
            }
            items.add(row.view(retrievals));
        }
        return new RunDetail(run, items);
    }

    /** 人工改判：只对已成功评分的题生效；passed 为 null 恢复自动结果。 */
    public RunDetail override(String tenantId, String userId, String evalRunId, String itemId, Boolean passed) {
        String user = requireUser(userId);
        RagEvalRepository repo = repo();
        String runId = requireId(evalRunId, "evalRunId");
        RunSummary run = repo.findRun(runId, tenant(tenantId), user);
        if (run == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval run not found");
        }
        if ("PENDING".equals(run.status()) || "RUNNING".equals(run.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "eval run is still running");
        }
        ItemRow item = repo.findItem(requireId(itemId, "itemId"), tenant(tenantId), user);
        if (item == null || !run.evalRunId().equals(item.evalRunId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "eval item not found");
        }
        if (!"SUCCEEDED".equals(item.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "item has no score to override");
        }
        repo.overrideItem(item.itemId(), tenant(tenantId), user, passed, now());
        repo.refreshFinalPassRate(run.evalRunId(), tenant(tenantId), user);
        return runDetail(tenantId, user, run.evalRunId());
    }

    // ----------------------------------------------------------------- helpers

    private RagEvalRepository repo() {
        RagEvalRepository repo = repositories.getIfAvailable();
        if (repo == null) {
            throw new BusinessException(ErrorCode.UNAVAILABLE, "rag eval repository is unavailable");
        }
        return repo;
    }

    private record ValidCase(String question, String expectedAnswer, List<String> expectedDocIds, String category) {
    }

    private static ValidCase validateCase(CaseRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "request is required");
        }
        String question = request.question() == null ? "" : request.question().trim();
        if (question.isEmpty() || question.length() > 4000) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "question must be 1..4000 chars");
        }
        String expectedAnswer = trimToNull(request.expectedAnswer());
        if (expectedAnswer != null && expectedAnswer.length() > 4000) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "expectedAnswer must be at most 4000 chars");
        }
        String category = trimToNull(request.category());
        if (category != null && category.length() > 64) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "category must be at most 64 chars");
        }
        List<String> docs = new ArrayList<>();
        if (request.expectedDocIds() != null) {
            for (String id : request.expectedDocIds()) {
                if (id == null || id.isBlank()) {
                    continue;
                }
                docs.add(id.trim());
                if (docs.size() > 50) {
                    throw new BusinessException(ErrorCode.BAD_REQUEST, "too many expected documents");
                }
            }
        }
        return new ValidCase(question, expectedAnswer, docs, category);
    }

    private static String datasetName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty() || name.length() > 128) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "dataset name must be 1..128 chars");
        }
        return name;
    }

    private static String description(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.length() > 500) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "description must be at most 500 chars");
        }
        return text.isEmpty() ? null : text;
    }

    private static String requireId(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 64) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, field + " is invalid");
        }
        return value.trim();
    }

    private static String requireUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "login is required");
        }
        return userId;
    }

    private static String tenant(String tenantId) {
        return tenantId == null ? "" : tenantId;
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        return text.isEmpty() ? null : text;
    }

    private static LocalDateTime now() {
        return UtcTimes.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
