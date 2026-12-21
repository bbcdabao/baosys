package baosys.ai.api.module.contract;

import baosys.ai.api.module.payloads.CreateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.KnowledgeSearchRequest;
import baosys.ai.api.module.payloads.UpdateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.UploadKnowledgeTextRequest;
import baosys.ai.api.module.responses.KnowledgeBaseResponse;
import baosys.ai.api.module.responses.KnowledgeChunkResponse;
import baosys.ai.api.module.responses.KnowledgeDocumentResponse;
import baosys.ai.api.module.responses.KnowledgeSearchResult;
import baosys.common.api.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 企业知识库（RAG）控制面契约（文件上传端点由控制器以 Multipart 形式补充提供）。
 */
public interface KnowledgeBaseApi {

    String PREFIX = "/v1/knowledge-bases";

    @GetMapping
    ApiResponse<List<KnowledgeBaseResponse>> listKnowledgeBases(
        @RequestParam(name = "keyword", required = false) String keyword
    );

    @PostMapping
    ApiResponse<KnowledgeBaseResponse> createKnowledgeBase(
        @Valid @RequestBody CreateKnowledgeBaseRequest request
    );

    @PutMapping("/{id}")
    ApiResponse<KnowledgeBaseResponse> updateKnowledgeBase(
        @PathVariable("id") long id,
        @Valid @RequestBody UpdateKnowledgeBaseRequest request
    );

    @DeleteMapping("/{id}")
    ApiResponse<Void> deleteKnowledgeBase(@PathVariable("id") long id);

    @GetMapping("/{id}/documents")
    ApiResponse<List<KnowledgeDocumentResponse>> listDocuments(@PathVariable("id") long id);

    @PostMapping("/{id}/documents/text")
    ApiResponse<KnowledgeDocumentResponse> createTextDocument(
        @PathVariable("id") long id,
        @Valid @RequestBody UploadKnowledgeTextRequest request
    );

    @PostMapping("/{id}/documents/{docId}/reindex")
    ApiResponse<KnowledgeDocumentResponse> reindexDocument(
        @PathVariable("id") long id,
        @PathVariable("docId") long docId
    );

    @DeleteMapping("/{id}/documents/{docId}")
    ApiResponse<Void> deleteDocument(
        @PathVariable("id") long id,
        @PathVariable("docId") long docId
    );

    @GetMapping("/{id}/documents/{docId}/chunks")
    ApiResponse<List<KnowledgeChunkResponse>> listChunks(
        @PathVariable("id") long id,
        @PathVariable("docId") long docId,
        @RequestParam(name = "limit", defaultValue = "100") int limit
    );

    @PostMapping("/search")
    ApiResponse<KnowledgeSearchResult> searchKnowledge(
        @Valid @RequestBody KnowledgeSearchRequest request
    );
}
