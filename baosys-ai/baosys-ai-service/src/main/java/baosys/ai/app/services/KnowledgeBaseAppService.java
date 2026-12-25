package baosys.ai.app.services;

import baosys.ai.api.module.payloads.CreateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.KnowledgeDocumentStatus;
import baosys.ai.api.module.payloads.KnowledgeSearchRequest;
import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.UpdateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.UploadKnowledgeTextRequest;
import baosys.ai.api.module.responses.KnowledgeBaseResponse;
import baosys.ai.api.module.responses.KnowledgeChunkResponse;
import baosys.ai.api.module.responses.KnowledgeDocumentResponse;
import baosys.ai.api.module.responses.KnowledgeSearchResult;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.kb.AiKnowledgeProperties;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.KnowledgeBaseEntity;
import baosys.ai.infra.persistence.KnowledgeBaseRepository;
import baosys.ai.infra.persistence.KnowledgeChunkEntity;
import baosys.ai.infra.persistence.KnowledgeDocumentEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.RuntimeKbIngestPayload;
import baosys.ai.infra.runtime.RuntimeKbIngestResult;
import baosys.ai.infra.runtime.RuntimeKbSearchPayload;
import baosys.ai.infra.runtime.RuntimeModelPayload;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 企业知识库（RAG）应用服务：负责知识库 CRUD、安全文档上传/切片摄取调度、权限前置过滤检索与切片预览。
 */
@Service
public class KnowledgeBaseAppService {

    private static final Logger LOG = LoggerFactory.getLogger(KnowledgeBaseAppService.class);
    private static final int ASYNC_TEXT_THRESHOLD_BYTES = 32 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
        ".md", ".markdown", ".txt", ".pdf", ".docx", ".html", ".htm", ".json", ".csv"
    );
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
        ".md", ".markdown", ".txt", ".html", ".htm", ".json", ".csv"
    );
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final KnowledgeBaseRepository repository;
    private final ModelRoutingService modelRoutingService;
    private final AiRuntimeClient runtimeClient;
    private final AiKnowledgeProperties kbProperties;
    private final ObjectMapper objectMapper;
    private final Executor asyncIngestExecutor;

    @Autowired
    public KnowledgeBaseAppService(
        KnowledgeBaseRepository repository,
        ModelRoutingService modelRoutingService,
        AiRuntimeClient runtimeClient,
        AiKnowledgeProperties kbProperties,
        ObjectMapper objectMapper
    ) {
        this(
            repository,
            modelRoutingService,
            runtimeClient,
            kbProperties,
            objectMapper,
            task -> Thread.ofVirtual().name("ai-kb-ingest-", 0).start(task)
        );
    }

    /**
     * 允许单测注入确定性执行器的构造器。
     */
    public KnowledgeBaseAppService(
        KnowledgeBaseRepository repository,
        ModelRoutingService modelRoutingService,
        AiRuntimeClient runtimeClient,
        AiKnowledgeProperties kbProperties,
        ObjectMapper objectMapper,
        Executor asyncIngestExecutor
    ) {
        this.repository = repository;
        this.modelRoutingService = modelRoutingService;
        this.runtimeClient = runtimeClient;
        this.kbProperties = kbProperties;
        this.objectMapper = objectMapper;
        this.asyncIngestExecutor = asyncIngestExecutor == null
            ? task -> Thread.ofVirtual().name("ai-kb-ingest-", 0).start(task)
            : asyncIngestExecutor;
    }

    public List<KnowledgeBaseResponse> listKnowledgeBases(String keyword) {
        List<KnowledgeBaseEntity> entities = repository.findAll(keyword);
        Map<Long, long[]> stats = repository.countDocumentsAndChunksByKbIds();
        return entities.stream()
            .map(e -> toKbResponse(e, stats.getOrDefault(e.id(), new long[] { 0L, 0L })))
            .toList();
    }

    public KnowledgeBaseResponse createKnowledgeBase(
        long accountId,
        CreateKnowledgeBaseRequest request
    ) {
        String kbCode = request.kbCode().trim();
        if (repository.existsByKbCode(kbCode)) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_401",
                "知识库编码已存在: " + kbCode
            );
        }
        KnowledgeVisibilityScope scope = request.visibilityScope() == null
            ? KnowledgeVisibilityScope.ALL_AI_USERS
            : request.visibilityScope();
        String requiredPermission = validateVisibilityPermission(scope, request.requiredPermission());

        int chunkSize = request.chunkSize() == null ? 600 : request.chunkSize();
        int chunkOverlap = request.chunkOverlap() == null ? 100 : request.chunkOverlap();
        validateChunkParams(chunkSize, chunkOverlap);

        KnowledgeBaseEntity saved = repository.insert(new KnowledgeBaseEntity(
            0L,
            kbCode,
            request.name().trim(),
            request.description() == null ? "" : request.description().trim(),
            request.embeddingModelId(),
            request.rerankModelId(),
            null,
            chunkSize,
            chunkOverlap,
            scope,
            requiredPermission,
            request.enabled() == null || request.enabled(),
            accountId,
            null,
            null
        ));
        return toKbResponse(saved, new long[] { 0L, 0L });
    }

    public KnowledgeBaseResponse updateKnowledgeBase(long id, UpdateKnowledgeBaseRequest request) {
        KnowledgeBaseEntity existing = requireKb(id);
        KnowledgeVisibilityScope scope = request.visibilityScope() == null
            ? existing.visibilityScope()
            : request.visibilityScope();
        String requiredPermission = validateVisibilityPermission(scope, request.requiredPermission());

        int chunkSize = request.chunkSize() == null ? existing.chunkSize() : request.chunkSize();
        int chunkOverlap = request.chunkOverlap() == null ? existing.chunkOverlap() : request.chunkOverlap();
        validateChunkParams(chunkSize, chunkOverlap);

        KnowledgeBaseEntity updated = repository.update(new KnowledgeBaseEntity(
            existing.id(),
            existing.kbCode(),
            request.name().trim(),
            request.description() == null ? "" : request.description().trim(),
            request.embeddingModelId(),
            request.rerankModelId(),
            existing.embeddingDim(),
            chunkSize,
            chunkOverlap,
            scope,
            requiredPermission,
            request.enabled() == null ? existing.enabled() : request.enabled(),
            existing.createdBy(),
            existing.createdAt(),
            existing.updatedAt()
        ));
        Map<Long, long[]> stats = repository.countDocumentsAndChunksByKbIds();
        return toKbResponse(updated, stats.getOrDefault(id, new long[] { 0L, 0L }));
    }

    public void deleteKnowledgeBase(long id) {
        requireKb(id);
        List<KnowledgeDocumentEntity> docs = repository.findDocumentsByKbId(id);
        repository.deleteById(id);
        for (KnowledgeDocumentEntity doc : docs) {
            deleteStoredFileQuietly(doc.storagePath());
        }
    }

    public List<KnowledgeDocumentResponse> listDocuments(long kbId) {
        requireKb(kbId);
        return repository.findDocumentsByKbId(kbId).stream()
            .map(this::toDocResponse)
            .toList();
    }

    public KnowledgeDocumentResponse createTextDocument(
        long accountId,
        long kbId,
        UploadKnowledgeTextRequest request
    ) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        String content = request.content();
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > kbProperties.getMaxFileSizeBytes()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_405", "文档内容超出大小限制");
        }
        String fileName = request.fileName() == null || request.fileName().isBlank()
            ? sanitizeFileName(request.title().trim() + ".md")
            : sanitizeFileName(request.fileName().trim());
        if (request.visibilityScope() != null) {
            validateVisibilityPermission(request.visibilityScope(), request.requiredPermission());
        }

        KnowledgeDocumentEntity doc = repository.insertDocument(new KnowledgeDocumentEntity(
            0L,
            kb.id(),
            request.title().trim(),
            fileName,
            "text/markdown",
            sha256Hex(bytes),
            bytes.length,
            null,
            content,
            KnowledgeDocumentStatus.PENDING,
            null,
            0,
            request.visibilityScope(),
            normalizeBlank(request.requiredPermission()),
            accountId,
            null,
            null
        ));
        if (bytes.length > ASYNC_TEXT_THRESHOLD_BYTES) {
            return ingestDocumentAsync(kb, doc, bytes);
        }
        return ingestDocument(kb, doc, bytes);
    }

    public KnowledgeDocumentResponse uploadFileDocument(
        long accountId,
        long kbId,
        MultipartFile file,
        String customTitle,
        KnowledgeVisibilityScope visibilityScope,
        String requiredPermission
    ) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        if (file == null || file.isEmpty()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_403", "上传文件不能为空");
        }
        if (file.getSize() > kbProperties.getMaxFileSizeBytes()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_405", "上传文件超出大小上限");
        }
        if (visibilityScope != null) {
            validateVisibilityPermission(visibilityScope, requiredPermission);
        }

        String originalName = sanitizeFileName(file.getOriginalFilename());
        String ext = extractExtension(originalName);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_404",
                "不支持的文件格式：" + ext + "，仅支持 Markdown/TXT/PDF/DOCX/HTML/JSON/CSV"
            );
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_406", "读取上传文件内容失败");
        }

        String storedPath = storeDocumentBytes(kb.id(), originalName, bytes);
        String rawText = TEXT_EXTENSIONS.contains(ext) ? new String(bytes, StandardCharsets.UTF_8) : null;
        String title = customTitle != null && !customTitle.isBlank()
            ? customTitle.trim()
            : stripExtension(originalName);
        String mimeType = file.getContentType() == null || file.getContentType().isBlank()
            ? inferMimeType(ext)
            : file.getContentType();

        KnowledgeDocumentEntity doc = repository.insertDocument(new KnowledgeDocumentEntity(
            0L,
            kb.id(),
            title,
            originalName,
            mimeType,
            sha256Hex(bytes),
            bytes.length,
            storedPath,
            rawText,
            KnowledgeDocumentStatus.PENDING,
            null,
            0,
            visibilityScope,
            normalizeBlank(requiredPermission),
            accountId,
            null,
            null
        ));
        return ingestDocumentAsync(kb, doc, bytes);
    }

    public KnowledgeDocumentResponse reindexDocument(long kbId, long docId) {
        KnowledgeBaseEntity kb = requireKb(kbId);
        KnowledgeDocumentEntity doc = repository.findDocumentById(kbId, docId)
            .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_402", "知识库文档不存在"));
        byte[] bytes = loadDocumentBytes(doc);
        if (doc.rawText() == null || (bytes != null && bytes.length > ASYNC_TEXT_THRESHOLD_BYTES)) {
            return ingestDocumentAsync(kb, doc, bytes);
        }
        return ingestDocument(kb, doc, bytes);
    }

    public void deleteDocument(long kbId, long docId) {
        KnowledgeDocumentEntity doc = repository.findDocumentById(kbId, docId)
            .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_402", "知识库文档不存在"));
        repository.deleteDocument(kbId, docId);
        deleteStoredFileQuietly(doc.storagePath());
    }

    public List<KnowledgeChunkResponse> listChunks(long kbId, long docId, int limit) {
        repository.findDocumentById(kbId, docId)
            .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_402", "知识库文档不存在"));
        return repository.findChunksByDocId(docId, limit).stream()
            .map(this::toChunkResponse)
            .toList();
    }

    /**
     * 权限前置过滤的在线召回命中测试：通过 Python LangGraph 执行面完成混合向量检索（含可选 Rerank）。
     */
    public KnowledgeSearchResult searchKnowledge(
        long accountId,
        Set<String> permissions,
        KnowledgeSearchRequest request
    ) {
        int topK = request.topK() == null ? 5 : request.topK();
        boolean useRerank = Boolean.TRUE.equals(request.useRerank());

        // 严格按当前用户权限过滤允许检索的知识库 ID 列表（防越权指定无权 KB ID）
        List<KnowledgeBaseEntity> authorizedKbs = repository.findAuthorizedEnabled(accountId, permissions);
        List<Long> scopedKbIds;
        if (request.knowledgeBaseIds() != null && !request.knowledgeBaseIds().isEmpty()) {
            Set<Long> allowedSet = authorizedKbs.stream().map(KnowledgeBaseEntity::id).collect(java.util.stream.Collectors.toSet());
            scopedKbIds = request.knowledgeBaseIds().stream().filter(allowedSet::contains).toList();
        } else {
            scopedKbIds = authorizedKbs.stream().map(KnowledgeBaseEntity::id).toList();
        }

        if (scopedKbIds.isEmpty()) {
            return new KnowledgeSearchResult(request.query().trim(), "EMPTY", 0, List.of());
        }

        Long preferredEmbeddingId = authorizedKbs.stream()
            .filter(kb -> scopedKbIds.contains(kb.id()) && kb.embeddingModelId() != null)
            .map(KnowledgeBaseEntity::embeddingModelId)
            .findFirst()
            .orElse(null);
        Long preferredRerankId = authorizedKbs.stream()
            .filter(kb -> scopedKbIds.contains(kb.id()) && kb.rerankModelId() != null)
            .map(KnowledgeBaseEntity::rerankModelId)
            .findFirst()
            .orElse(null);

        RuntimeModelPayload embeddingPayload = resolveOptionalModel(ModelType.EMBEDDING, preferredEmbeddingId);
        RuntimeModelPayload rerankPayload = useRerank
            ? resolveOptionalModel(ModelType.RERANK, preferredRerankId)
            : null;

        return runtimeClient.searchKnowledge(new RuntimeKbSearchPayload(
            request.query().trim(),
            accountId,
            permissions == null ? List.of() : permissions.stream().sorted().toList(),
            scopedKbIds,
            topK,
            useRerank && rerankPayload != null,
            embeddingPayload,
            rerankPayload
        ));
    }

    private KnowledgeDocumentResponse ingestDocumentAsync(
        KnowledgeBaseEntity kb,
        KnowledgeDocumentEntity doc,
        byte[] fileBytes
    ) {
        KnowledgeDocumentEntity indexing = repository.updateDocumentStatus(
            doc.id(),
            KnowledgeDocumentStatus.INDEXING,
            null,
            0
        );
        Map<String, String> mdcContext = MDC.getCopyOfContextMap();
        asyncIngestExecutor.execute(() -> {
            Map<String, String> previousMdc = MDC.getCopyOfContextMap();
            try {
                if (mdcContext != null) {
                    MDC.setContextMap(mdcContext);
                } else {
                    MDC.clear();
                }
                executeIngestCall(kb, indexing, fileBytes);
            } finally {
                if (previousMdc != null) {
                    MDC.setContextMap(previousMdc);
                } else {
                    MDC.clear();
                }
            }
        });
        return toDocResponse(indexing);
    }

    private KnowledgeDocumentResponse ingestDocument(
        KnowledgeBaseEntity kb,
        KnowledgeDocumentEntity doc,
        byte[] fileBytes
    ) {
        repository.updateDocumentStatus(doc.id(), KnowledgeDocumentStatus.INDEXING, null, 0);
        return executeIngestCall(kb, doc, fileBytes);
    }

    private KnowledgeDocumentResponse executeIngestCall(
        KnowledgeBaseEntity kb,
        KnowledgeDocumentEntity doc,
        byte[] fileBytes
    ) {
        try {
            RuntimeModelPayload embeddingModel = resolveOptionalModel(
                ModelType.EMBEDDING,
                kb.embeddingModelId()
            );
            RuntimeKbIngestResult result = runtimeClient.ingestKnowledgeDocument(
                new RuntimeKbIngestPayload(
                    kb.id(),
                    doc.id(),
                    doc.title(),
                    doc.fileName(),
                    doc.mimeType(),
                    doc.rawText(),
                    fileBytes == null ? null : Base64.getEncoder().encodeToString(fileBytes),
                    kb.chunkSize(),
                    kb.chunkOverlap(),
                    embeddingModel
                )
            );
            KnowledgeDocumentStatus status = parseStatus(result.status());
            KnowledgeDocumentEntity updated = repository.updateDocumentStatus(
                doc.id(),
                status,
                result.errorMessage(),
                result.chunkCount()
            );
            return toDocResponse(updated);
        } catch (RuntimeException ex) {
            LOG.warn("Python runtime KB ingest failed for docId={}", doc.id(), ex);
            KnowledgeDocumentEntity failed = repository.updateDocumentStatus(
                doc.id(),
                KnowledgeDocumentStatus.FAILED,
                "文档摄取失败：" + ex.getMessage(),
                0
            );
            return toDocResponse(failed);
        }
    }

    private RuntimeModelPayload resolveOptionalModel(ModelType type, Long preferredId) {
        Optional<ResolvedModel> found = modelRoutingService.findModel(type, preferredId, null);
        return found.map(RuntimeModelPayload::from).orElse(null);
    }

    private KnowledgeBaseEntity requireKb(long id) {
        return repository.findById(id)
            .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_401", "知识库不存在"));
    }

    private static String validateVisibilityPermission(
        KnowledgeVisibilityScope scope,
        String requiredPermission
    ) {
        String normalized = normalizeBlank(requiredPermission);
        if (scope == KnowledgeVisibilityScope.PERMISSION_REQUIRED && normalized == null) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_401",
                "当可见范围为「按权限编码控制」时，必须指定所需权限编码"
            );
        }
        return scope == KnowledgeVisibilityScope.PERMISSION_REQUIRED ? normalized : null;
    }

    private static void validateChunkParams(int chunkSize, int chunkOverlap) {
        if (chunkOverlap >= chunkSize) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_402",
                "切片重叠长度必须小于切片大小"
            );
        }
    }

    private String storeDocumentBytes(long kbId, String safeName, byte[] bytes) {
        try {
            Path root = Path.of(kbProperties.getStorageDir()).toAbsolutePath().normalize();
            Path dir = root.resolve("kb-" + kbId).normalize();
            if (!dir.startsWith(root)) {
                throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_407", "非法存储路径");
            }
            Files.createDirectories(dir);
            String targetName = UUID.randomUUID().toString().replace("-", "") + "_" + safeName;
            Path target = dir.resolve(targetName).normalize();
            if (!target.startsWith(dir)) {
                throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_407", "非法目标文件路径");
            }
            Files.write(target, bytes);
            return target.toString();
        } catch (IOException ex) {
            throw new AiBusinessException(HttpStatus.INTERNAL_SERVER_ERROR, "AI_500_401", "保存知识库文件失败");
        }
    }

    private byte[] loadDocumentBytes(KnowledgeDocumentEntity doc) {
        if (doc.storagePath() != null && !doc.storagePath().isBlank()) {
            Path path = Path.of(doc.storagePath());
            if (Files.exists(path)) {
                try {
                    return Files.readAllBytes(path);
                } catch (IOException ex) {
                    LOG.warn("Failed to read stored KB document path={}", doc.storagePath(), ex);
                }
            }
        }
        if (doc.rawText() != null) {
            return doc.rawText().getBytes(StandardCharsets.UTF_8);
        }
        return null;
    }

    private static void deleteStoredFileQuietly(String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(Path.of(storagePath));
        } catch (IOException ignored) {
            // Non-fatal cleanup.
        }
    }

    private KnowledgeBaseResponse toKbResponse(KnowledgeBaseEntity e, long[] stats) {
        return new KnowledgeBaseResponse(
            e.id(),
            e.kbCode(),
            e.name(),
            e.description(),
            e.embeddingModelId(),
            e.rerankModelId(),
            e.embeddingDim(),
            e.chunkSize(),
            e.chunkOverlap(),
            e.visibilityScope(),
            e.requiredPermission(),
            e.enabled(),
            stats[0],
            stats[1],
            e.createdBy(),
            e.createdAt(),
            e.updatedAt()
        );
    }

    private KnowledgeDocumentResponse toDocResponse(KnowledgeDocumentEntity doc) {
        return new KnowledgeDocumentResponse(
            doc.id(),
            doc.knowledgeBaseId(),
            doc.title(),
            doc.fileName(),
            doc.mimeType(),
            doc.fileSizeBytes(),
            doc.status(),
            doc.errorMessage(),
            doc.chunkCount(),
            doc.visibilityScope(),
            doc.requiredPermission(),
            doc.createdBy(),
            doc.createdAt(),
            doc.updatedAt()
        );
    }

    private KnowledgeChunkResponse toChunkResponse(KnowledgeChunkEntity chunk) {
        Map<String, Object> meta = Collections.emptyMap();
        if (chunk.metadataJson() != null && !chunk.metadataJson().isBlank()) {
            try {
                Map<String, Object> parsed = objectMapper.readValue(chunk.metadataJson(), MAP_TYPE);
                if (parsed != null) {
                    meta = parsed;
                }
            } catch (RuntimeException ignored) {
                // Keep empty map.
            }
        }
        return new KnowledgeChunkResponse(
            chunk.id(),
            chunk.knowledgeBaseId(),
            chunk.documentId(),
            chunk.chunkIndex(),
            chunk.sectionTitle(),
            chunk.content(),
            chunk.tokenEstimate(),
            chunk.embeddingDim(),
            meta,
            chunk.createdAt()
        );
    }

    private static KnowledgeDocumentStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return KnowledgeDocumentStatus.READY;
        }
        try {
            return KnowledgeDocumentStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return KnowledgeDocumentStatus.READY;
        }
    }

    private static String normalizeBlank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String sanitizeFileName(String raw) {
        String name = raw == null || raw.isBlank() ? "document.txt" : raw.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        String cleaned = name.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]", "_");
        return cleaned.isBlank() ? "document.txt" : cleaned;
    }

    private static String extractExtension(String fileName) {
        int idx = fileName.lastIndexOf('.');
        return idx < 0 ? "" : fileName.substring(idx).toLowerCase(Locale.ROOT);
    }

    private static String stripExtension(String fileName) {
        int idx = fileName.lastIndexOf('.');
        return idx <= 0 ? fileName : fileName.substring(0, idx);
    }

    private static String inferMimeType(String ext) {
        return switch (ext) {
            case ".md", ".markdown" -> "text/markdown";
            case ".pdf" -> "application/pdf";
            case ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case ".html", ".htm" -> "text/html";
            case ".json" -> "application/json";
            case ".csv" -> "text/csv";
            default -> "text/plain";
        };
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
