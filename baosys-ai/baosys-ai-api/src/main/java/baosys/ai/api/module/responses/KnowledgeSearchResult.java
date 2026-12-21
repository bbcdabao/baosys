package baosys.ai.api.module.responses;

import java.util.List;

/**
 * 知识库在线召回命中测试结果。
 */
public record KnowledgeSearchResult(
    String query,
    String engine,
    int latencyMs,
    List<KnowledgeCitation> hits
) {}
