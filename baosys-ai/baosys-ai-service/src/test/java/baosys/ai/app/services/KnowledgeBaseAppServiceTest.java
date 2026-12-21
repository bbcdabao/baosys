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
import baosys.ai.infra.kb.SimpleTextChunker;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.persistence.KnowledgeBaseEntity;
import baosys.ai.infra.persistence.KnowledgeBaseRepository;
import baosys.ai.infra.persistence.KnowledgeChunkEntity;
import baosys.ai.infra.persistence.KnowledgeDocumentEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class KnowledgeBaseAppServiceTest {

    private InMemoryKbRepo kbRepo;
    private KnowledgeBaseAppService service;

    @BeforeEach
    void setUp() {
        kbRepo = new InMemoryKbRepo();
        JsonMapper mapper = JsonMapper.builder().build();
        AiRuntimeProperties runtimeProps = new AiRuntimeProperties();
        runtimeProps.setEnabled(false);
        AiRuntimeClient runtimeClient = new AiRuntimeClient(runtimeProps, mapper);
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
            kbRepo, modelRouting, runtimeProps, runtimeClient, kbProps, mapper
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
    void chunksMarkdownDocumentAndEnforcesPermissionPrefilteringOnSearch() {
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
                "# 外包人员账号安全规范\n外包人员测试环境账号有效期默认 30 天，且必须设置初始强密码。\n\n## 审批要求\n需由直属主管通过 AI 助手提交二次确认。",
                null,
                null
            )
        );
        assertThat(doc.status()).isEqualTo(KnowledgeDocumentStatus.READY);
        assertThat(doc.chunkCount()).isGreaterThanOrEqualTo(2);

        // 无权限用户即使显式指定 restrictedKb.id() 也绝不能召回任何片段
        KnowledgeSearchResult denied = service.searchKnowledge(
            202L,
            Set.of("AI:chat:use", "AI:kb:search"),
            new KnowledgeSearchRequest("外包账号有效期", List.of(restrictedKb.id()), 5, false)
        );
        assertThat(denied.hits()).isEmpty();

        // 持有 MGR:user:list 权限的授权用户可以准确召回并拿到引用溯源
        KnowledgeSearchResult allowed = service.searchKnowledge(
            101L,
            Set.of("AI:chat:use", "AI:kb:search", "MGR:user:list"),
            new KnowledgeSearchRequest("外包", List.of(restrictedKb.id()), 5, false)
        );
        assertThat(allowed.hits()).isNotEmpty();
        assertThat(allowed.hits().get(0).documentTitle()).isEqualTo("外包账号规范");
        assertThat(allowed.hits().get(0).snippet()).contains("30 天");
    }

    private static final class InMemoryKbRepo extends KnowledgeBaseRepository {

        private final AtomicLong kbSeq = new AtomicLong(1L);
        private final AtomicLong docSeq = new AtomicLong(1L);
        private final AtomicLong chunkSeq = new AtomicLong(1L);
        private final Map<Long, KnowledgeBaseEntity> kbs = new LinkedHashMap<>();
        private final Map<Long, KnowledgeDocumentEntity> docs = new LinkedHashMap<>();
        private final List<KnowledgeChunkEntity> chunks = new ArrayList<>();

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

        @Override
        public void replaceChunks(long kbId, long docId, List<SimpleTextChunker.ChunkDraft> drafts) {
            chunks.removeIf(c -> c.documentId() == docId);
            for (SimpleTextChunker.ChunkDraft d : drafts) {
                chunks.add(new KnowledgeChunkEntity(
                    chunkSeq.getAndIncrement(), kbId, docId, d.chunkIndex(),
                    d.sectionTitle(), d.content(), d.tokenEstimate(), "{}", null, OffsetDateTime.now()
                ));
            }
        }

        @Override
        public List<KnowledgeCitation> searchAuthorizedChunksFallback(
            long accountId,
            Set<String> permissions,
            List<Long> requestedKbIds,
            String query,
            int topK
        ) {
            Set<Long> allowedKbIds = findAuthorizedEnabled(accountId, permissions).stream()
                .map(KnowledgeBaseEntity::id)
                .filter(id -> requestedKbIds == null || requestedKbIds.isEmpty() || requestedKbIds.contains(id))
                .collect(java.util.stream.Collectors.toSet());
            List<KnowledgeCitation> hits = new ArrayList<>();
            int idx = 1;
            for (KnowledgeChunkEntity ch : chunks) {
                if (!allowedKbIds.contains(ch.knowledgeBaseId())) {
                    continue;
                }
                if (ch.content().contains(query)) {
                    KnowledgeBaseEntity kb = kbs.get(ch.knowledgeBaseId());
                    KnowledgeDocumentEntity doc = docs.get(ch.documentId());
                    hits.add(new KnowledgeCitation(
                        idx++, kb.id(), kb.name(), doc.id(), doc.title(),
                        ch.id(), ch.chunkIndex(), ch.sectionTitle(), ch.content(), 0.9
                    ));
                }
            }
            return hits;
        }
    }
}
