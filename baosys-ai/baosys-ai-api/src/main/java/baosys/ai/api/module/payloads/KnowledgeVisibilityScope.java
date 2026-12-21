package baosys.ai.api.module.payloads;

/**
 * 知识库与文档访问权限可见范围（用于 RAG 检索前置权限过滤）。
 */
public enum KnowledgeVisibilityScope {
    ALL_AI_USERS,
    PERMISSION_REQUIRED,
    OWNER_ONLY
}
