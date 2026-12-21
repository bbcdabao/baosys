package baosys.ai.api.module.responses;

/**
 * RAG 回答与知识库召回命中溯源条目。
 */
public record KnowledgeCitation(
    int index,
    long knowledgeBaseId,
    String knowledgeBaseName,
    long documentId,
    String documentTitle,
    long chunkId,
    int chunkIndex,
    String sectionTitle,
    String snippet,
    double score
) {}
