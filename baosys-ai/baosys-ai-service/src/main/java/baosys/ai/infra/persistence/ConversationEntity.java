package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.WorkflowStatus;
import java.time.OffsetDateTime;

/**
 * {@code ai_conversation} 表实体。
 */
public record ConversationEntity(
    long id,
    String sessionUuid,
    long accountId,
    String sourceSystemCode,
    String title,
    WorkflowStatus workflowStatus,
    Long activeTemplateId,
    String workflowStateJson,
    OffsetDateTime expiresAt,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt,
    String engineType,
    String threadId,
    Long activeWorkflowId,
    Integer activeWorkflowVersion
) {

    public static final String ENGINE_LEGACY = "LEGACY";
    public static final String ENGINE_LANGGRAPH = "LANGGRAPH";

    /**
     * 兼容历史构造签名，默认绑定 {@code LEGACY} 引擎并以 {@code sessionUuid} 作为线程标识。
     */
    public ConversationEntity(
        long id,
        String sessionUuid,
        long accountId,
        String sourceSystemCode,
        String title,
        WorkflowStatus workflowStatus,
        Long activeTemplateId,
        String workflowStateJson,
        OffsetDateTime expiresAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {
        this(
            id,
            sessionUuid,
            accountId,
            sourceSystemCode,
            title,
            workflowStatus,
            activeTemplateId,
            workflowStateJson,
            expiresAt,
            createdAt,
            updatedAt,
            ENGINE_LEGACY,
            sessionUuid,
            null,
            null
        );
    }

    public boolean isLangGraphEngine() {
        return ENGINE_LANGGRAPH.equalsIgnoreCase(engineType);
    }
}
