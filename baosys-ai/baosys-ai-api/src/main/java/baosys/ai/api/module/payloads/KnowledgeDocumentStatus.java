package baosys.ai.api.module.payloads;

/**
 * 知识库文档解析与向量化索引状态。
 */
public enum KnowledgeDocumentStatus {
    PENDING,
    INDEXING,
    READY,
    FAILED
}
