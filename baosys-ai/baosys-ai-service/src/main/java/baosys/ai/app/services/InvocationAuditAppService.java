package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.api.module.responses.InvocationAuditResponse;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.common.api.PageResponse;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * AI 调用审计日志查询应用服务。
 */
@Service
public class InvocationAuditAppService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final InvocationAuditRepository repository;
    private final ObjectMapper objectMapper;

    public InvocationAuditAppService(
        InvocationAuditRepository repository,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public PageResponse<InvocationAuditResponse> list(
        String templateCode,
        String targetSystemCode,
        Boolean success,
        int page,
        int size
    ) {
        int offset = Math.multiplyExact(page, size);
        long total = repository.count(templateCode, targetSystemCode, success);
        List<InvocationAuditResponse> items = total == 0L
            ? List.of()
            : repository.findPage(templateCode, targetSystemCode, success, offset, size)
                .stream()
                .map(this::toResponse)
                .toList();
        return PageResponse.of(items, total, page, size);
    }

    public InvocationAuditResponse getById(long id) {
        InvocationAuditEntity entity = repository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.NOT_FOUND,
            "AI_404_201",
            "调用审计记录不存在"
        ));
        return toResponse(entity);
    }

    private InvocationAuditResponse toResponse(InvocationAuditEntity entity) {
        return new InvocationAuditResponse(
            entity.id(),
            entity.traceId(),
            entity.accountId(),
            entity.conversationId(),
            entity.templateId(),
            entity.templateCode(),
            entity.targetSystemCode(),
            entity.httpMethod(),
            entity.resolvedUrl(),
            parseMap(entity.maskedRequestJson()),
            entity.httpStatus(),
            entity.success(),
            entity.errorCode(),
            entity.errorMessage(),
            entity.latencyMs(),
            entity.llmModelUsed(),
            entity.promptTokens(),
            entity.completionTokens(),
            entity.createdAt()
        );
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : new LinkedHashMap<>(parsed);
    }
}
