package baosys.ai.app.controllers;

import baosys.ai.api.module.contract.KnowledgeBaseApi;
import baosys.ai.api.module.payloads.CreateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.KnowledgeSearchRequest;
import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import baosys.ai.api.module.payloads.UpdateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.UploadKnowledgeTextRequest;
import baosys.ai.api.module.responses.KnowledgeBaseResponse;
import baosys.ai.api.module.responses.KnowledgeChunkResponse;
import baosys.ai.api.module.responses.KnowledgeDocumentResponse;
import baosys.ai.api.module.responses.KnowledgeSearchResult;
import baosys.ai.app.services.KnowledgeBaseAppService;
import baosys.common.api.ApiResponse;
import baosys.common.web.TraceIds;
import java.util.List;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 企业知识库（RAG）管理、文档上传与权限隔离召回测试控制器。
 */
@RestController
@RequestMapping(KnowledgeBaseApi.PREFIX)
public class KnowledgeBaseController implements KnowledgeBaseApi {

    private final KnowledgeBaseAppService knowledgeBaseAppService;

    public KnowledgeBaseController(KnowledgeBaseAppService knowledgeBaseAppService) {
        this.knowledgeBaseAppService = knowledgeBaseAppService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:list')")
    public ApiResponse<List<KnowledgeBaseResponse>> listKnowledgeBases(String keyword) {
        return ApiResponse.success(
            knowledgeBaseAppService.listKnowledgeBases(keyword),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<KnowledgeBaseResponse> createKnowledgeBase(CreateKnowledgeBaseRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            knowledgeBaseAppService.createKnowledgeBase(accountId, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<KnowledgeBaseResponse> updateKnowledgeBase(
        long id,
        UpdateKnowledgeBaseRequest request
    ) {
        return ApiResponse.success(
            knowledgeBaseAppService.updateKnowledgeBase(id, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<Void> deleteKnowledgeBase(long id) {
        knowledgeBaseAppService.deleteKnowledgeBase(id);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:list')")
    public ApiResponse<List<KnowledgeDocumentResponse>> listDocuments(long id) {
        return ApiResponse.success(
            knowledgeBaseAppService.listDocuments(id),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<KnowledgeDocumentResponse> createTextDocument(
        long id,
        UploadKnowledgeTextRequest request
    ) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            knowledgeBaseAppService.createTextDocument(accountId, id, request),
            TraceIds.current()
        );
    }

    /**
     * 上传本地文件（Markdown/TXT/PDF/DOCX/HTML/JSON/CSV）至指定知识库并触发索引。
     */
    @PostMapping(path = "/{id}/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<KnowledgeDocumentResponse> uploadFileDocument(
        @PathVariable("id") long id,
        @RequestPart("file") MultipartFile file,
        @RequestParam(name = "title", required = false) String title,
        @RequestParam(name = "visibilityScope", required = false) KnowledgeVisibilityScope visibilityScope,
        @RequestParam(name = "requiredPermission", required = false) String requiredPermission
    ) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            knowledgeBaseAppService.uploadFileDocument(
                accountId,
                id,
                file,
                title,
                visibilityScope,
                requiredPermission
            ),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<KnowledgeDocumentResponse> reindexDocument(long id, long docId) {
        return ApiResponse.success(
            knowledgeBaseAppService.reindexDocument(id, docId),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:manage')")
    public ApiResponse<Void> deleteDocument(long id, long docId) {
        knowledgeBaseAppService.deleteDocument(id, docId);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:list')")
    public ApiResponse<List<KnowledgeChunkResponse>> listChunks(long id, long docId, int limit) {
        return ApiResponse.success(
            knowledgeBaseAppService.listChunks(id, docId, limit),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:kb:search')")
    public ApiResponse<KnowledgeSearchResult> searchKnowledge(KnowledgeSearchRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            knowledgeBaseAppService.searchKnowledge(accountId, permissions, request),
            TraceIds.current()
        );
    }
}
