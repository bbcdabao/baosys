package baosys.ai.infra.runtime;

import java.util.List;
import java.util.Map;

/**
 * 发送至 {@code baosys-ai-runtime} 的单轮 LangGraph 对话执行载荷。
 *
 * <p>安全红线：{@code bearerToken} 仅用于运行期透传，已在 {@link #toString()} 中脱敏屏蔽。</p>
 */
public record RuntimeChatPayload(
    String sessionUuid,
    String threadId,
    Long conversationId,
    long accountId,
    String sourceSystemCode,
    String message,
    String inputMode,
    List<String> permissions,
    Map<String, Object> pageContext,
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
     * 兼容 Phase 1 构造签名。
     */
    public RuntimeChatPayload(
        String sessionUuid,
        String threadId,
        long accountId,
        String sourceSystemCode,
        String message,
        String inputMode,
        List<String> permissions,
        Map<String, Object> pageContext,
        boolean voiceReply,
        RuntimeModelPayload primaryModel,
        RuntimeModelPayload fastModel
    ) {
        this(
            sessionUuid,
            threadId,
            null,
            accountId,
            sourceSystemCode,
            message,
            inputMode,
            permissions,
            pageContext,
            voiceReply,
            "",
            primaryModel,
            fastModel,
            List.of(),
            List.of(),
            List.of(),
            null,
            null
        );
    }

    /**
     * 兼容 Phase 2 构造签名。
     */
    public RuntimeChatPayload(
        String sessionUuid,
        String threadId,
        Long conversationId,
        long accountId,
        String sourceSystemCode,
        String message,
        String inputMode,
        List<String> permissions,
        Map<String, Object> pageContext,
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
            message,
            inputMode,
            permissions,
            pageContext,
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

    /**
     * 兼容 Phase 3 构造签名。
     */
    public RuntimeChatPayload(
        String sessionUuid,
        String threadId,
        Long conversationId,
        long accountId,
        String sourceSystemCode,
        String message,
        String inputMode,
        List<String> permissions,
        Map<String, Object> pageContext,
        boolean voiceReply,
        String bearerToken,
        RuntimeModelPayload primaryModel,
        RuntimeModelPayload fastModel,
        List<RuntimeTemplatePayload> availableTemplates,
        List<RuntimeKnowledgeBasePayload> availableKnowledgeBases,
        RuntimeModelPayload embeddingModel,
        RuntimeModelPayload rerankModel
    ) {
        this(
            sessionUuid,
            threadId,
            conversationId,
            accountId,
            sourceSystemCode,
            message,
            inputMode,
            permissions,
            pageContext,
            voiceReply,
            bearerToken,
            primaryModel,
            fastModel,
            availableTemplates,
            availableKnowledgeBases,
            List.of(),
            embeddingModel,
            rerankModel
        );
    }

    @Override
    public String toString() {
        return "RuntimeChatPayload[sessionUuid=" + sessionUuid
            + ", threadId=" + threadId
            + ", accountId=" + accountId
            + ", sourceSystemCode=" + sourceSystemCode
            + ", bearerToken=***"
            + ", templates=" + (availableTemplates == null ? 0 : availableTemplates.size())
            + ", kbs=" + (availableKnowledgeBases == null ? 0 : availableKnowledgeBases.size())
            + ", workflows=" + (availableWorkflows == null ? 0 : availableWorkflows.size()) + "]";
    }
}
