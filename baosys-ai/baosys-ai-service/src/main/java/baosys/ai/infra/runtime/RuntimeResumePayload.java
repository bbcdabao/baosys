package baosys.ai.infra.runtime;

import java.util.List;
import java.util.Map;

/**
 * 恢复挂起中的 LangGraph 子图断点（{@code Command(resume=...)}）请求载荷。
 *
 * <p>敏感槽位仅允许携带内存保险箱匿名票据 {@code vault://tk_...}，绝不携带明文密码。</p>
 */
public record RuntimeResumePayload(
    String sessionUuid,
    String threadId,
    Long conversationId,
    long accountId,
    String sourceSystemCode,
    String action,
    String message,
    String slotKey,
    String vaultTicket,
    Map<String, Object> values,
    Map<String, String> sensitiveTickets,
    List<String> permissions,
    boolean voiceReply,
    String bearerToken,
    RuntimeModelPayload primaryModel,
    RuntimeModelPayload fastModel,
    List<RuntimeTemplatePayload> availableTemplates,
    List<RuntimeKnowledgeBasePayload> availableKnowledgeBases,
    List<RuntimeVisualWorkflowPayload> availableWorkflows,
    RuntimeModelPayload embeddingModel,
    RuntimeModelPayload rerankModel
) {

    /**
     * 兼容 Phase 2 构造签名。
     */
    public RuntimeResumePayload(
        String sessionUuid,
        String threadId,
        Long conversationId,
        long accountId,
        String sourceSystemCode,
        String action,
        String message,
        String slotKey,
        String vaultTicket,
        Map<String, Object> values,
        Map<String, String> sensitiveTickets,
        List<String> permissions,
        boolean voiceReply,
        String bearerToken,
        RuntimeModelPayload primaryModel,
        RuntimeModelPayload fastModel,
        List<RuntimeTemplatePayload> availableTemplates
    ) {
        this(
            sessionUuid,
            threadId,
            conversationId,
            accountId,
            sourceSystemCode,
            action,
            message,
            slotKey,
            vaultTicket,
            values,
            sensitiveTickets,
            permissions,
            voiceReply,
            bearerToken,
            primaryModel,
            fastModel,
            availableTemplates,
            List.of(),
            List.of(),
            null,
            null
        );
    }

    @Override
    public String toString() {
        return "RuntimeResumePayload[sessionUuid=" + sessionUuid
            + ", action=" + action
            + ", slotKey=" + slotKey
            + ", workflows=" + (availableWorkflows == null ? 0 : availableWorkflows.size())
            + ", bearerToken=***]";
    }
}
