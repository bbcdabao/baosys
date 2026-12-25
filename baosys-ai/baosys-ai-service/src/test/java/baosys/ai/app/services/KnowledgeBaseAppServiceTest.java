package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CreateKnowledgeBaseRequest;
import baosys.ai.api.module.payloads.KnowledgeDocumentStatus;
import baosys.ai.api.module.payloads.KnowledgeSearchRequest;
import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import baosys.ai.api.module.payloads.UploadKnowledgeTextRequest;
import baosys.ai.api.module.responses.KnowledgeCitation;
import baosys.ai.api.module.responses.KnowledgeDocumentResponse;
import baosys.ai.api.module.responses.KnowledgeSearchResult;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.kb.AiKnowledgeProperties;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.persistence.KnowledgeBaseEntity;
import baosys.ai.infra.persistence.KnowledgeBaseRepository;
import baosys.ai.infra.persistence.KnowledgeDocumentEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import baosys.ai.infra.runtime.RuntimeKbIngestPayload;
import baosys.ai.infra.runtime.RuntimeKbIngestResult;
import baosys.ai.infra.runtime.RuntimeKbSearchPayload;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.json.JsonMapper;

class KnowledgeBaseAppServiceTest {

    private InMemoryKbRepo kbRepo;
    private AtomicReference<RuntimeKbIngestPayload> lastIngestPayload;
    private AtomicReference<RuntimeKbSearchPayload> lastSearchPayload;
    private AtomicBoolean failIngest;
    private KnowledgeBaseAppService service;

    @BeforeEach
    void setUp() {
        kbRepo = new InMemoryKbRepo();
        lastIngestPayload = new AtomicReference<>();
        lastSearchPayload = new AtomicReference<>();
        failIngest = new AtomicBoolean(false);
        JsonMapper mapper = JsonMapper.builder().build();
        AiRuntimeProperties runtimeProps = new AiRuntimeProperties();
        AiRuntimeClient runtimeClient = new AiRuntimeClient(runtimeProps, mapper) {
            @Override
            public RuntimeKbIngestResult ingestKnowledgeDocument(RuntimeKbIngestPayload payload) {
                lastIngestPayload.set(payload);
                if (failIngest.get()) {
                    throw new AiBusinessException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "AI_503_011",
                        "无法连接 LangGraph 执行引擎"
                    );
                }
                return new RuntimeKbIngestResult(payload.documentId(), "READY", 2, null, null);
            }

            @Override
            public KnowledgeSearchResult searchKnowledge(RuntimeKbSearchPayload payload) {
                lastSearchPayload.set(payload);
                List<KnowledgeCitation> hits = List.of(new KnowledgeCitation(
                    1,
                    payload.knowledgeBaseIds().get(0),
                    "IT 账号安全管理制度",
                    1L,
                    "外包账号规范",
                    10L,
                    0,
                    "外包人员账号安全规范",
                    "外包人员测试环境账号有效期默认 30 天，且必须设置初始强密码。",
                    0.92
                ));
                return new KnowledgeSearchResult(payload.query(), "HYBRID_PGVECTOR_RRF", 12, hits);
            }
        };
        ModelRoutingService modelRouting = new ModelRoutingService(null, null, mapper) {
            @Override
            public Optional<baosys.ai.infra.model.ResolvedModel> findModel(
                baosys.ai.api.module.payloads.ModelType type,
                Long preferredModelId,
                Long templateModelId
            ) {
                return Optional.empty();
            }
        };
        AiKnowledgeProperties kbProps = new AiKnowledgeProperties();
        service = new KnowledgeBaseAppService(
            kbRepo, modelRouting, runtimeClient, kbProps, mapper
        );
    }

    @Test
    void validatesVisibilityPermissionAndChunkConstraints() {
        assertThatThrownBy(() -> service.createKnowledgeBase(
            101L,
            new CreateKnowledgeBaseRequest(
                "sec_policy", "安全制度", "", null, null, 600, 100,
                KnowledgeVisibilityScope.PERMISSION_REQUIRED, null, true
            )
        )).isInstanceOf(AiBusinessException.class)
            .hasMessageContaining("必须指定所需权限编码");

        assertThatThrownBy(() -> service.createKnowledgeBase(
            101L,
            new CreateKnowledgeBaseRequest(
                "bad_chunk", "坏切片", "", null, null, 300, 300,
                KnowledgeVisibilityScope.ALL_AI_USERS, null, true
            )
        )).isInstanceOf(AiBusinessException.class)
            .hasMessageContaining("切片重叠长度必须小于切片大小");
    }

    @Test
    void delegatesIngestAndEnforcesPermissionPrefilteringBeforeRuntimeSearch() {
        var restrictedKb = service.createKnowledgeBase(
            101L,
            new CreateKnowledgeBaseRequest(
                "it_sec_policy",
                "IT 账号安全管理制度",
                "外包与正式员工账号安全规范",
                null,
                null,
                300,
                50,
                KnowledgeVisibilityScope.PERMISSION_REQUIRED,
                "MGR:user:list",
                true
            )
        );

        KnowledgeDocumentResponse doc = service.createTextDocument(
            101L,
            restrictedKb.id(),
            new UploadKnowledgeTextRequest(
                "外包账号规范",
                "contractor-policy.md",
                "# 外包人员账号安全规范\n外包人员测试环境账号有效期默认 30 天，且必须设置初始强密码。",
                null,
                null
            )
        );
        assertThat(doc.status()).isEqualTo(KnowledgeDocumentStatus.READY);
        assertThat(doc.chunkCount()).isEqualTo(2);
        assertThat(lastIngestPayload.get().knowledgeBaseId()).isEqualTo(restrictedKb.id());

        // 无权限用户即使显式指定 restrictedKb.id() 也会在 Java 侧前置拦截，绝不发往 Runtime
        KnowledgeSearchResult denied = service.searchKnowledge(
            202L,
            Set.of("AI:chat:use", "AI:kb:search"),
            new KnowledgeSearchRequest("外包账号有效期", List.of(restrictedKb.id()), 5, false)
        );
        assertThat(denied.engine()).isEqualTo("EMPTY");
        assertThat(denied.hits()).isEmpty();
        assertThat(lastSearchPayload.get()).isNull();

        // 持有 MGR:user:list 权限的授权用户可以命中 Runtime 混合检索并拿到引用溯源
        KnowledgeSearchResult allowed = service.searchKnowledge(
            101L,
            Set.of("AI:chat:use", "AI:kb:search", "MGR:user:list"),
            new KnowledgeSearchRequest("外包", List.of(restrictedKb.id()), 5, false)
        );
        assertThat(allowed.engine()).isEqualTo("HYBRID_PGVECTOR_RRF");
        assertThat(allowed.hits()).hasSize(1);
        assertThat(allowed.hits().get(0).documentTitle()).isEqualTo("外包账号规范");
        assertThat(lastSearchPayload.get().knowledgeBaseIds()).containsExactly(restrictedKb.id());

        // Runtime 不可用时文档清晰标记为 FAILED
        failIngest.set(true);
        KnowledgeDocumentResponse failedDoc = service.createTextDocument(
            101L,
            restrictedKb.id(),
            new UploadKnowledgeTextRequest("异常测试", "fail.md", "内容", null, null)
        );
        assertThat(failedDoc.status()).isEqualTo(KnowledgeDocumentStatus.FAILED);
        assertThat(failedDoc.errorMessage()).contains("无法连接 LangGraph 执行引擎");
    }

    @Test
    void uploadsFileDocumentAsynchronouslyAndPropagatesMdcTraceId(@TempDir Path tempDir) {
        JsonMapper mapper = JsonMapper.builder().build();
        AtomicReference<Runnable> pendingTask = new AtomicReference<>();
        AtomicReference<String> observedTraceId = new AtomicReference<>();

        AiRuntimeClient asyncClient = new AiRuntimeClient(new AiRuntimeProperties(), mapper) {
            @Override
            public RuntimeKbIngestResult ingestKnowledgeDocument(RuntimeKbIngestPayload payload) {
                observedTraceId.set(MDC.get("traceId"));
                return new RuntimeKbIngestResult(payload.documentId(), "READY", 4, 1536, null);
            }
        };
        ModelRoutingService emptyRouting = new ModelRoutingService(null, null, mapper) {
            @Override
            public Optional<baosys.ai.infra.model.ResolvedModel> findModel(
                baosys.ai.api.module.payloads.ModelType type,
                Long preferredModelId,
                Long templateModelId
            ) {
                return Optional.empty();
            }
        };
        AiKnowledgeProperties props = new AiKnowledgeProperties();
        props.setStorageDir(tempDir.toString());
        KnowledgeBaseAppService asyncService = new KnowledgeBaseAppService(
            kbRepo,
            emptyRouting,
            asyncClient,
            props,
            mapper,
            pendingTask::set
        );

        var kb = asyncService.createKnowledgeBase(
            101L,
            new CreateKnowledgeBaseRequest(
                "async_kb", "异步知识库", "", null, null, 600, 100,
                KnowledgeVisibilityScope.ALL_AI_USERS, null, true
            )
        );
        MockMultipartFile file = new MockMultipartFile(
            "file",
            "handbook.md",
            "text/markdown",
            "# 员工手册\n这是一份异步摄取文档。".getBytes(StandardCharsets.UTF_8)
        );

        MDC.put("traceId", "trace-kb-async-001");
        KnowledgeDocumentResponse immediate;
        try {
            immediate = asyncService.uploadFileDocument(101L, kb.id(), file, null, null, null);
        } finally {
            MDC.clear();
        }

        // 文件上传后立即返回 INDEXING，不阻塞 HTTP 请求
        assertThat(immediate.status()).isEqualTo(KnowledgeDocumentStatus.INDEXING);
        assertThat(pendingTask.get()).isNotNull();

        // 模拟虚拟线程后台执行并校验 MDC 透传与最终 READY 状态
        pendingTask.get().run();
        assertThat(observedTraceId.get()).isEqualTo("trace-kb-async-001");
        List<KnowledgeDocumentResponse> docs = asyncService.listDocuments(kb.id());
        assertThat(docs).hasSize(1);
        assertThat(docs.get(0).status()).isEqualTo(KnowledgeDocumentStatus.READY);
        assertThat(docs.get(0).chunkCount()).isEqualTo(4);
    }

    private static final class InMemoryKbRepo extends KnowledgeBaseRepository {

        private final AtomicLong kbSeq = new AtomicLong(1L);
        private final AtomicLong docSeq = new AtomicLong(1L);
        private final Map<Long, KnowledgeBaseEntity> kbs = new LinkedHashMap<>();
        private final Map<Long, KnowledgeDocumentEntity> docs = new LinkedHashMap<>();

        InMemoryKbRepo() {
            super(null);
        }

        @Override
        public List<KnowledgeBaseEntity> findAll(String keyword) {
            return new ArrayList<>(kbs.values());
        }

        @Override
        public List<KnowledgeBaseEntity> findAuthorizedEnabled(long accountId, Set<String> permissions) {
            return kbs.values().stream()
                .filter(KnowledgeBaseEntity::enabled)
                .filter(kb -> isVisibleToUser(
                    kb.visibilityScope(), kb.requiredPermission(), kb.createdBy(), accountId, permissions
                ))
                .toList();
        }

        @Override
        public Optional<KnowledgeBaseEntity> findById(long id) {
            return Optional.ofNullable(kbs.get(id));
        }

        @Override
        public boolean existsByKbCode(String kbCode) {
            return kbs.values().stream().anyMatch(k -> k.kbCode().equals(kbCode));
        }

        @Override
        public KnowledgeBaseEntity insert(KnowledgeBaseEntity e) {
            long id = kbSeq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            KnowledgeBaseEntity saved = new KnowledgeBaseEntity(
                id, e.kbCode(), e.name(), e.description(), e.embeddingModelId(), e.rerankModelId(),
                e.embeddingDim(), e.chunkSize(), e.chunkOverlap(), e.visibilityScope(),
                e.requiredPermission(), e.enabled(), e.createdBy(), now, now
            );
            kbs.put(id, saved);
            return saved;
        }

        @Override
        public Map<Long, long[]> countDocumentsAndChunksByKbIds() {
            return new HashMap<>();
        }

        @Override
        public List<KnowledgeDocumentEntity> findDocumentsByKbId(long kbId) {
            return docs.values().stream()
                .filter(d -> d.knowledgeBaseId() == kbId)
                .toList();
        }

        @Override
        public KnowledgeDocumentEntity insertDocument(KnowledgeDocumentEntity d) {
            long id = docSeq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            KnowledgeDocumentEntity saved = new KnowledgeDocumentEntity(
                id, d.knowledgeBaseId(), d.title(), d.fileName(), d.mimeType(), d.contentSha256(),
                d.fileSizeBytes(), d.storagePath(), d.rawText(), d.status(), d.errorMessage(),
                d.chunkCount(), d.visibilityScope(), d.requiredPermission(), d.createdBy(), now, now
            );
            docs.put(id, saved);
            return saved;
        }

        @Override
        public KnowledgeDocumentEntity updateDocumentStatus(
            long docId,
            KnowledgeDocumentStatus status,
            String errorMessage,
            int chunkCount
        ) {
            KnowledgeDocumentEntity prev = docs.get(docId);
            KnowledgeDocumentEntity next = new KnowledgeDocumentEntity(
                prev.id(), prev.knowledgeBaseId(), prev.title(), prev.fileName(), prev.mimeType(),
                prev.contentSha256(), prev.fileSizeBytes(), prev.storagePath(), prev.rawText(),
                status, errorMessage, chunkCount, prev.visibilityScope(), prev.requiredPermission(),
                prev.createdBy(), prev.createdAt(), OffsetDateTime.now()
            );
            docs.put(docId, next);
            return next;
        }
    }
}
