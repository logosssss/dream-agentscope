package com.zhu.access.api.controller.knowledge;

import com.zhu.access.api.dto.knowledge.KnowledgeBaseCreateRequest;
import com.zhu.access.api.dto.knowledge.KnowledgeBaseDetail;
import com.zhu.access.api.dto.knowledge.KnowledgeBaseRenameRequest;
import com.zhu.access.api.dto.knowledge.KnowledgeDocumentContent;
import com.zhu.access.api.dto.knowledge.KnowledgeDocumentDetail;
import com.zhu.access.api.dto.knowledge.KnowledgeDocumentUploadRequest;
import com.zhu.access.api.dto.knowledge.KnowledgeLimits;
import com.zhu.access.application.auth.gate.AccessAccountGate;
import com.zhu.access.application.knowledge.KnowledgeAppService;
import com.zhu.access.config.KnowledgeProperties;
import com.zhu.common.context.TenantContext;
import com.zhu.common.context.UserContext;
import com.zhu.common.dto.ApiResult;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import com.zhu.state.api.knowledge.KnowledgeBaseItem;
import com.zhu.state.api.knowledge.KnowledgeDocumentItem;
import java.io.IOException;
import java.util.List;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 用户私有知识库入口。JSON 正文，或 PDF/DOCX/XLSX/PPTX/HTML/纯文本文件（同步抽取正文）；索引异步跑。
 */
@RestController
public class KnowledgeController {

    private final KnowledgeAppService knowledge;

    private final AccessAccountGate accounts;

    private final KnowledgeProperties knowledgeProperties;

    private final MultipartProperties multipart;

    public KnowledgeController(
            KnowledgeAppService knowledge,
            AccessAccountGate accounts,
            KnowledgeProperties knowledgeProperties,
            MultipartProperties multipart) {
        this.knowledge = knowledge;
        this.accounts = accounts;
        this.knowledgeProperties = knowledgeProperties;
        this.multipart = multipart;
    }

    /** 显式建库。 */
    @PostMapping("/api/kb")
    public ApiResult<KnowledgeBaseItem> createBase(@RequestBody(required = false) KnowledgeBaseCreateRequest request) {
        accounts.requireActive();
        KnowledgeBaseCreateRequest body =
                request == null ? new KnowledgeBaseCreateRequest(null, null) : request;
        return ApiResult.ok(knowledge.createBase(
                TenantContext.get(), UserContext.get(), body.name(), body.agentId()));
    }

    /** 本人知识库列表。每行带建库时间，不读文档。 */
    @GetMapping("/api/kb")
    public ApiResult<List<KnowledgeBaseItem>> listBases() {
        accounts.requireActive();
        return ApiResult.ok(knowledge.listBases(TenantContext.get(), UserContext.get()));
    }

    /** 给知识库改名（不换归属 Agent）。 */
    @PutMapping("/api/kb/{kbId}")
    public ApiResult<KnowledgeBaseItem> renameBase(
            @PathVariable String kbId, @RequestBody(required = false) KnowledgeBaseRenameRequest request) {
        accounts.requireActive();
        KnowledgeBaseRenameRequest body = request == null ? new KnowledgeBaseRenameRequest(null) : request;
        return ApiResult.ok(knowledge.renameBase(
                TenantContext.get(), UserContext.get(), kbId, body.name()));
    }

    /**
     * 当前生效的知识库上限：原始文件上限取 Spring multipart 实际配置（Nacos infra，不热更），
     * 正文上限取 agentscope.knowledge.max-content-bytes（Nacos 业务配置，可热更）。
     * 前端据此做上传前校验与提示，不再写死 MB 数。
     */
    @GetMapping("/api/kb/limits")
    public ApiResult<KnowledgeLimits> limits() {
        accounts.requireActive();
        long file = multipart.getMaxFileSize() == null ? -1 : multipart.getMaxFileSize().toBytes();
        long request = multipart.getMaxRequestSize() == null ? -1 : multipart.getMaxRequestSize().toBytes();
        long maxFile;
        if (file < 0) {
            maxFile = request;
        } else if (request < 0) {
            maxFile = file;
        } else {
            maxFile = Math.min(file, request);
        }
        return ApiResult.ok(new KnowledgeLimits(maxFile, knowledgeProperties.maxContentBytes()));
    }

    /**
     * 别人的库按找不到处理。带创建时间，不读文档。
     */
    @GetMapping("/api/kb/{kbId}")
    public ApiResult<KnowledgeBaseDetail> getBase(@PathVariable String kbId) {
        accounts.requireActive();
        return ApiResult.ok(knowledge.getBase(TenantContext.get(), UserContext.get(), kbId));
    }

    /** 删库及下属文档、向量和对象。 */
    @DeleteMapping("/api/kb/{kbId}")
    public ApiResult<Void> deleteBase(@PathVariable String kbId) {
        accounts.requireActive();
        knowledge.deleteBase(TenantContext.get(), UserContext.get(), kbId);
        return ApiResult.ok(null);
    }

    /** 某库文档列表（每文档最新一版，无正文）。 */
    @GetMapping("/api/kb/{kbId}/documents")
    public ApiResult<List<KnowledgeDocumentItem>> listDocuments(@PathVariable String kbId) {
        accounts.requireActive();
        return ApiResult.ok(knowledge.listDocuments(TenantContext.get(), UserContext.get(), kbId));
    }

    /**
     * 上传或更新正文。立即返回 PENDING；索引在后台。
     * 带 docId 视为更新（新 version）。
     */
    @PostMapping("/api/kb/documents")
    public ApiResult<KnowledgeDocumentItem> upload(
            @RequestBody(required = false) KnowledgeDocumentUploadRequest request) {
        accounts.requireActive();
        KnowledgeDocumentUploadRequest body =
                request == null ? new KnowledgeDocumentUploadRequest(null, null, null, null) : request;
        return ApiResult.ok(knowledge.upload(
                TenantContext.get(),
                UserContext.get(),
                body.kbId(),
                body.docId(),
                body.title(),
                body.content()));
    }

    /**
     * 文件进知识库。multipart：kbId 必填；docId/title 可选；file 必填。
     * 同步抽取正文（失败即拒绝、不落库）；原件进对象存储，附件表挂 DOCUMENT。
     */
    @PostMapping(value = "/api/kb/documents/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResult<KnowledgeDocumentItem> uploadFile(
            @RequestParam("kbId") String kbId,
            @RequestParam(value = "docId", required = false) String docId,
            @RequestParam(value = "title", required = false) String title,
            @RequestPart("file") MultipartFile file) {
        accounts.requireActive();
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "file is required");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "file cannot be read");
        }
        return ApiResult.ok(knowledge.uploadFile(
                TenantContext.get(),
                UserContext.get(),
                kbId,
                docId,
                title,
                file.getOriginalFilename(),
                file.getContentType(),
                bytes));
    }

    /** 轮询索引进度。 */
    @GetMapping("/api/kb/documents/{docId}/status")
    public ApiResult<KnowledgeDocumentItem> status(
            @PathVariable String docId, @RequestParam("version") int version) {
        accounts.requireActive();
        return ApiResult.ok(knowledge.status(TenantContext.get(), UserContext.get(), docId, version));
    }

    /**
     * 别人的按找不到。看最新一版的状态和时间，不读正文，也不改状态。
     */
    @GetMapping("/api/kb/documents/{docId}")
    public ApiResult<KnowledgeDocumentDetail> document(@PathVariable String docId) {
        accounts.requireActive();
        return ApiResult.ok(knowledge.document(TenantContext.get(), UserContext.get(), docId));
    }

    /** 本人某一文档最新一版的正文（查看 / 编辑弹窗用）。 */
    @GetMapping("/api/kb/documents/{docId}/content")
    public ApiResult<KnowledgeDocumentContent> content(@PathVariable String docId) {
        accounts.requireActive();
        return ApiResult.ok(knowledge.documentContent(TenantContext.get(), UserContext.get(), docId));
    }

    /** 失败或仍 PENDING 时可重试索引。 */
    @PostMapping("/api/kb/documents/{docId}/reindex")
    public ApiResult<KnowledgeDocumentItem> reindex(
            @PathVariable String docId, @RequestParam("version") int version) {
        accounts.requireActive();
        return ApiResult.ok(knowledge.reindex(TenantContext.get(), UserContext.get(), docId, version));
    }

    /** 删文档全部版本、向量和对象。 */
    @DeleteMapping("/api/kb/documents/{docId}")
    public ApiResult<Void> deleteDocument(@PathVariable String docId) {
        accounts.requireActive();
        knowledge.deleteDocument(TenantContext.get(), UserContext.get(), docId);
        return ApiResult.ok(null);
    }
}
