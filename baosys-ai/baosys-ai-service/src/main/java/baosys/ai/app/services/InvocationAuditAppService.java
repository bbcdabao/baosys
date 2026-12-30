package baosys.ai.app.services;

import baosys.ai.api.module.responses.InvocationAuditResponse;
import baosys.ai.api.module.responses.InvocationAuditStatsResponse;
import baosys.ai.api.module.responses.SystemInvocationStat;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.common.api.PageResponse;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * AI 调用审计日志与出站统计查询应用服务。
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

    public InvocationAuditStatsResponse stats(int days) {
        int safeDays = Math.max(1, Math.min(days, 90));
        OffsetDateTime since = OffsetDateTime.now(ZoneOffset.UTC).minusDays(safeDays);
        List<InvocationAuditRepository.SystemStatsRow> rows = repository.aggregateBySystemSince(since);

        long totalCalls = 0L;
        long totalSuccess = 0L;
        long weightedLatencySum = 0L;
        long totalPromptTokens = 0L;
        long totalCompletionTokens = 0L;
        List<SystemInvocationStat> systems = new ArrayList<>(rows.size());

        for (InvocationAuditRepository.SystemStatsRow row : rows) {
            long failed = Math.max(0L, row.totalCalls() - row.successCalls());
            double rate = computeSuccessRate(row.successCalls(), row.totalCalls());
            systems.add(new SystemInvocationStat(
                row.targetSystemCode(),
                row.totalCalls(),
                row.successCalls(),
                failed,
                rate,
                row.avgLatencyMs(),
                row.maxLatencyMs(),
                row.totalPromptTokens(),
                row.totalCompletionTokens(),
                row.lastCalledAt()
            ));
            totalCalls += row.totalCalls();
            totalSuccess += row.successCalls();
            weightedLatencySum += (long) row.avgLatencyMs() * row.totalCalls();
            totalPromptTokens += row.totalPromptTokens();
            totalCompletionTokens += row.totalCompletionTokens();
        }

        long totalFailed = Math.max(0L, totalCalls - totalSuccess);
        double overallRate = computeSuccessRate(totalSuccess, totalCalls);
        int overallAvgLatency = totalCalls == 0L ? 0 : (int) Math.round((double) weightedLatencySum / totalCalls);

        return new InvocationAuditStatsResponse(
            safeDays,
            totalCalls,
            totalSuccess,
            totalFailed,
            overallRate,
            overallAvgLatency,
            totalPromptTokens,
            totalCompletionTokens,
            systems
        );
    }

    public InvocationAuditResponse getById(long id) {
        InvocationAuditEntity entity = repository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.NOT_FOUND,
            "AI_404_201",
            "调用审计记录不存在"
        ));
        return toResponse(entity);
    }

    private static double computeSuccessRate(long success, long total) {
        if (total <= 0L) {
            return 0.0;
        }
        return Math.round(((double) success * 1000.0) / total) / 10.0;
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
