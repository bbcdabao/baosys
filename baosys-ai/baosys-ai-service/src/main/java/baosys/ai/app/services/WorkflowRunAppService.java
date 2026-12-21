package baosys.ai.app.services;

import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowRunDetailResponse;
import baosys.ai.api.module.responses.WorkflowRunSummaryResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.persistence.WorkflowNodeRunEntity;
import baosys.ai.infra.persistence.WorkflowRunEntity;
import baosys.ai.infra.persistence.WorkflowRunRepository;
import baosys.common.web.TraceIds;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 工作流运行轨迹持久化与可视化排错查询服务。
 *
 * <p>安全红线：落库前对输入与输出 Map 执行递归敏感字段脱敏，杜绝明文密码、API Key、JWT 或保险箱票据写入审计表。</p>
 */
@Service
public class WorkflowRunAppService {

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowRunAppService.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final List<String> SENSITIVE_KEY_TOKENS = List.of(
        "password",
        "passwd",
        "pwd",
        "secret",
        "token",
        "apikey",
        "api_key",
        "authorization",
        "ticket"
    );

    private final WorkflowRunRepository repository;
    private final ObjectMapper objectMapper;

    public WorkflowRunAppService(WorkflowRunRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /**
     * 记录一次沙箱 Dry-Run 调试的完整运行与逐节点轨迹（落库异常不阻断主流程）。
     */
    @Transactional
    public void recordDryRunBestEffort(
        Long workflowId,
        String workflowCode,
        int workflowVersion,
        long accountId,
        String userQuery,
        Map<String, Object> inputs,
        WorkflowDryRunResponse result
    ) {
        if (result == null) {
            return;
        }
        try {
            String status = resolveStatus(result.success(), result.interrupted());
            Map<String, Object> inputMap = new LinkedHashMap<>();
            inputMap.put("userQuery", userQuery == null ? "" : userQuery);
            if (inputs != null && !inputs.isEmpty()) {
                inputMap.put("inputs", maskRecursive(inputs));
            }
            Map<String, Object> outputMap = new LinkedHashMap<>();
            outputMap.put("engine", result.engine());
            outputMap.put("interrupted", result.interrupted());
            if (result.replyText() != null) {
                outputMap.put("replyText", result.replyText());
            }
            persistRunWithNodes(
                workflowId,
                workflowCode,
                workflowVersion,
                accountId,
                null,
                true,
                status,
                inputMap,
                outputMap,
                result.errorMessage(),
                result.totalLatencyMs(),
                result.nodeTraces()
            );
        } catch (Exception ex) {
            LOG.warn("Failed to persist workflow dry-run trace wfCode={}", workflowCode, ex);
        }
    }

    /**
     * 记录真实对话回合中可视化工作流子图的执行与逐节点轨迹。
     */
    @Transactional
    public void recordChatWorkflowRunBestEffort(
        Long workflowId,
        String workflowCode,
        int workflowVersion,
        long accountId,
        Long conversationId,
        String replyText,
        boolean interrupted,
        Boolean executionSuccess,
        int totalLatencyMs,
        List<WorkflowDryRunResponse.WorkflowDryRunNodeTrace> nodeTraces
    ) {
        try {
            boolean ok = !Boolean.FALSE.equals(executionSuccess);
            String status = resolveStatus(ok, interrupted);
            Map<String, Object> outputMap = new LinkedHashMap<>();
            outputMap.put("replyText", replyText == null ? "" : replyText);
            outputMap.put("interrupted", interrupted);
            if (executionSuccess != null) {
                outputMap.put("executionSuccess", executionSuccess);
            }
            persistRunWithNodes(
                workflowId,
                workflowCode == null || workflowCode.isBlank() ? "visual_workflow" : workflowCode,
                workflowVersion,
                accountId,
                conversationId,
                false,
                status,
                Map.of("conversationId", conversationId == null ? 0L : conversationId),
                outputMap,
                null,
                totalLatencyMs,
                nodeTraces
            );
        } catch (Exception ex) {
            LOG.warn("Failed to persist chat workflow run trace wfId={}", workflowId, ex);
        }
    }

    public List<WorkflowRunSummaryResponse> listRuns(
        Long workflowId,
        String workflowCode,
        String status,
        Boolean dryRun,
        Integer limit
    ) {
        int safeLimit = limit == null ? 50 : Math.max(1, Math.min(limit, 200));
        return repository.findRuns(workflowId, workflowCode, status, dryRun, safeLimit).stream()
            .map(this::toSummary)
            .toList();
    }

    public WorkflowRunDetailResponse getRunDetail(long runId) {
        WorkflowRunEntity run = repository.findRunById(runId)
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_502",
                "工作流运行记录不存在: " + runId
            ));
        List<WorkflowRunDetailResponse.WorkflowNodeRunView> nodes = repository.findNodeRunsByRunId(runId)
            .stream()
            .map(n -> new WorkflowRunDetailResponse.WorkflowNodeRunView(
                n.id(),
                n.nodeId(),
                n.nodeType(),
                n.nodeLabel(),
                n.status(),
                parseMap(n.maskedOutputJson()),
                n.errorMessage(),
                n.latencyMs(),
                n.executedAt()
            ))
            .toList();

        return new WorkflowRunDetailResponse(
            run.id(),
            run.runUuid(),
            run.workflowId(),
            run.workflowCode(),
            run.workflowVersion(),
            run.accountId(),
            run.conversationId(),
            run.traceId(),
            run.dryRun(),
            run.status(),
            parseMap(run.maskedInputJson()),
            parseMap(run.maskedOutputJson()),
            run.errorMessage(),
            run.latencyMs(),
            run.startedAt(),
            run.finishedAt(),
            nodes
        );
    }

    private void persistRunWithNodes(
        Long workflowId,
        String workflowCode,
        int workflowVersion,
        long accountId,
        Long conversationId,
        boolean dryRun,
        String status,
        Map<String, Object> inputMap,
        Map<String, Object> outputMap,
        String errorMessage,
        int latencyMs,
        List<WorkflowDryRunResponse.WorkflowDryRunNodeTrace> nodeTraces
    ) {
        OffsetDateTime now = OffsetDateTime.now();
        WorkflowRunEntity savedRun = repository.insertRun(new WorkflowRunEntity(
            0L,
            UUID.randomUUID().toString(),
            workflowId,
            workflowCode,
            workflowVersion,
            accountId,
            conversationId,
            TraceIds.current(),
            dryRun,
            status,
            writeJson(maskRecursive(inputMap)),
            writeJson(maskRecursive(outputMap)),
            errorMessage,
            Math.max(0, latencyMs),
            now,
            now
        ));

        if (nodeTraces != null && !nodeTraces.isEmpty()) {
            List<WorkflowNodeRunEntity> nodeEntities = new ArrayList<>(nodeTraces.size());
            for (WorkflowDryRunResponse.WorkflowDryRunNodeTrace tr : nodeTraces) {
                nodeEntities.add(new WorkflowNodeRunEntity(
                    0L,
                    savedRun.id(),
                    tr.nodeId() == null ? "unknown" : tr.nodeId(),
                    tr.nodeType() == null ? "unknown" : tr.nodeType(),
                    tr.label(),
                    tr.state() == null ? "DONE" : tr.state().toUpperCase(Locale.ROOT),
                    writeJson(maskRecursive(tr.outputPreview() == null ? Map.of() : tr.outputPreview())),
                    tr.errorMessage(),
                    Math.max(0, tr.latencyMs()),
                    now
                ));
            }
            repository.insertNodeRuns(savedRun.id(), nodeEntities);
        }
    }

    private WorkflowRunSummaryResponse toSummary(WorkflowRunEntity run) {
        return new WorkflowRunSummaryResponse(
            run.id(),
            run.runUuid(),
            run.workflowId(),
            run.workflowCode(),
            run.workflowVersion(),
            run.accountId(),
            run.conversationId(),
            run.traceId(),
            run.dryRun(),
            run.status(),
            run.errorMessage(),
            run.latencyMs(),
            run.startedAt(),
            run.finishedAt()
        );
    }

    private static String resolveStatus(boolean success, boolean interrupted) {
        if (!success) {
            return "FAILED";
        }
        return interrupted ? "INTERRUPTED" : "COMPLETED";
    }

    @SuppressWarnings("unchecked")
    static Object maskRecursive(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String str) {
            if (str.startsWith("vault://") || str.startsWith("Bearer ")) {
                return "******";
            }
            return str;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> masked = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (isSensitiveKey(key)) {
                    masked.put(key, "******");
                } else {
                    masked.put(key, maskRecursive(entry.getValue()));
                }
            }
            return masked;
        }
        if (value instanceof List<?> list) {
            List<Object> masked = new ArrayList<>(list.size());
            for (Object item : list) {
                masked.add(maskRecursive(item));
            }
            return masked;
        }
        return value;
    }

    private static boolean isSensitiveKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        for (String token : SENSITIVE_KEY_TOKENS) {
            if (lower.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj == null ? Map.of() : obj);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
            return parsed == null ? Map.of() : parsed;
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
