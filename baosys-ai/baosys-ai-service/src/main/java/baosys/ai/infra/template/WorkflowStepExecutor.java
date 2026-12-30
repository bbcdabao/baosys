package baosys.ai.infra.template;

import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.api.module.responses.WorkflowStepExecutionView;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.outbound.OutboundEndpointResolver;
import baosys.ai.infra.outbound.OutboundPathGuard;
import baosys.ai.infra.outbound.OutboundStaticHeaderService;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 多 RESTful 接口工作流顺序执行器。
 *
 * <p>支持在单次工作流中依次编排多个白名单子系统 REST 接口：每一步可独立指定目标服务、条件跳过、
 * 透传用户 JWT 执行并落脱敏审计，同时将响应中提取的输出变量写入上下文供后续步骤 {@code {{var}}} 引用。</p>
 */
@Component
public class WorkflowStepExecutor {

    private final TargetServiceRepository targetServiceRepository;
    private final SafeTemplateRenderer renderer;
    private final TargetApiExecutor targetApiExecutor;
    private final OutboundEndpointResolver endpointResolver;
    private final OutboundStaticHeaderService staticHeaderService;
    private final ObjectMapper objectMapper;

    public WorkflowStepExecutor(
        TargetServiceRepository targetServiceRepository,
        SafeTemplateRenderer renderer,
        TargetApiExecutor targetApiExecutor,
        ObjectMapper objectMapper
    ) {
        this(
            targetServiceRepository,
            renderer,
            targetApiExecutor,
            OutboundEndpointResolver.staticOnly(),
            new OutboundStaticHeaderService(
                new AesGcmCryptoService(new AiCryptoProperties()),
                objectMapper
            ),
            objectMapper
        );
    }

    @Autowired
    public WorkflowStepExecutor(
        TargetServiceRepository targetServiceRepository,
        SafeTemplateRenderer renderer,
        TargetApiExecutor targetApiExecutor,
        OutboundEndpointResolver endpointResolver,
        OutboundStaticHeaderService staticHeaderService,
        ObjectMapper objectMapper
    ) {
        this.targetServiceRepository = targetServiceRepository;
        this.renderer = renderer;
        this.targetApiExecutor = targetApiExecutor;
        this.endpointResolver = endpointResolver;
        this.staticHeaderService = staticHeaderService;
        this.objectMapper = objectMapper;
    }

    /**
     * 按定义顺序执行（或在 Dry-Run 模式下预览）多步 RESTful 工作流。
     */
    public MultiStepExecutionResult executeSteps(
        ApiTemplateEntity template,
        List<WorkflowStepPayload> steps,
        List<SafeTemplateRenderer.SlotSpec> slotSpecs,
        Map<String, Object> mergedSlotValues,
        long accountId,
        Long conversationId,
        String bearerToken,
        String llmModelUsed,
        boolean executeHttp
    ) {
        Map<String, Object> stepOutputs = new LinkedHashMap<>();
        List<WorkflowStepExecutionView> stepViews = new ArrayList<>(steps.size());
        Map<String, Object> aggregatedOutputs = new LinkedHashMap<>();

        boolean overallSuccess = true;
        Integer lastHttpStatus = null;
        Long lastAuditId = null;
        int totalLatencyMs = 0;
        String firstErrorMessage = null;
        Object lastExtractedData = null;
        TargetApiExecutor.TargetExecutionResult lastFailure = null;
        Map<String, Object> maskedSlotValues = Collections.emptyMap();

        for (WorkflowStepPayload step : steps) {
            if (!shouldExecuteStep(step, mergedSlotValues, stepOutputs)) {
                stepViews.add(new WorkflowStepExecutionView(
                    step.stepKey(),
                    step.name(),
                    step.httpMethod(),
                    step.pathTemplate(),
                    null,
                    false,
                    true,
                    null,
                    true,
                    0,
                    null,
                    null,
                    Map.of(),
                    null
                ));
                continue;
            }

            long serviceId = step.targetServiceId() != null
                ? step.targetServiceId()
                : template.targetServiceId();
            TargetServiceEntity service = targetServiceRepository.findById(serviceId)
                .orElseThrow(() -> new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_109",
                    "工作流步骤 " + step.stepKey() + " 绑定的目标服务白名单不存在: " + serviceId
                ));

            if (executeHttp && !service.enabled()) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_108",
                    "工作流步骤 " + step.stepKey() + " 绑定的目标服务白名单已停用: " + service.serviceCode()
                );
            }

            // 在 Dry-Run 仅预览模式下，为尚未真实执行的前序输出变量提供占位标记，便于直观查看拼装效果。
            Map<String, Object> effectiveExtra = executeHttp
                ? stepOutputs
                : buildPreviewExtraVars(steps, step, stepOutputs);

            String resolvedBaseUrl = executeHttp
                ? endpointResolver.resolveBaseUrl(service).baseUrl()
                : endpointResolver.resolvePreviewBaseUrl(service);

            RenderedHttpRequest rendered = renderer.renderWithExtraVariables(
                step.httpMethod(),
                resolvedBaseUrl,
                step.pathTemplate(),
                step.queryTemplate(),
                step.headersTemplate(),
                step.bodyTemplate(),
                slotSpecs,
                mergedSlotValues,
                effectiveExtra
            );
            maskedSlotValues = rendered.maskedSlotValues();

            if (!rendered.isReadyToExecute()) {
                String validationErr = "步骤 " + step.name() + " 参数校验未通过：" + rendered.validationErrors();
                stepViews.add(new WorkflowStepExecutionView(
                    step.stepKey(),
                    step.name(),
                    step.httpMethod(),
                    rendered.maskedUrl(),
                    rendered.maskedBody(),
                    false,
                    false,
                    null,
                    false,
                    0,
                    validationErr,
                    null,
                    Map.of(),
                    null
                ));
                overallSuccess = false;
                firstErrorMessage = validationErr;
                break;
            }

            if (!executeHttp) {
                stepViews.add(new WorkflowStepExecutionView(
                    step.stepKey(),
                    step.name(),
                    step.httpMethod(),
                    rendered.maskedUrl(),
                    rendered.maskedBody(),
                    false,
                    false,
                    null,
                    true,
                    0,
                    null,
                    null,
                    Map.of(),
                    null
                ));
                continue;
            }

            OutboundPathGuard.validateResolvedUrl(
                rendered.resolvedUrl(),
                resolvedBaseUrl,
                staticHeaderService.parseAllowedPathPrefixes(service.allowedPathPrefixesJson()),
                service.serviceCode()
            );

            TargetAuthMode stepAuthMode = step.authMode() != null ? step.authMode() : template.authMode();
            Map<String, String> staticHeaders = stepAuthMode == TargetAuthMode.STATIC_HEADER
                ? staticHeaderService.decryptHeaders(service.staticHeadersCiphertext())
                : Map.of();
            String extractPath = step.responseExtractPath() != null && !step.responseExtractPath().isBlank()
                ? step.responseExtractPath()
                : template.responseExtractPath();

            TargetApiExecutor.TargetExecutionResult exec = targetApiExecutor.execute(
                new TargetApiExecutor.ExecutionCommand(
                    accountId,
                    conversationId,
                    template.id(),
                    template.templateCode() + ":" + step.stepKey(),
                    template.targetSystemCode(),
                    stepAuthMode,
                    bearerToken,
                    staticHeaders,
                    service.effectiveResponseProtocol(),
                    service.successCodes(),
                    service.timeoutMs(),
                    extractPath,
                    rendered,
                    llmModelUsed,
                    null,
                    null
                )
            );

            lastHttpStatus = exec.httpStatus();
            lastAuditId = exec.auditId();
            totalLatencyMs += exec.latencyMs();
            lastExtractedData = exec.extractedResponse();

            Map<String, Object> producedVars = new LinkedHashMap<>();
            if (exec.success() && step.outputMappings() != null && !step.outputMappings().isEmpty()) {
                producedVars = extractOutputVariables(exec, step.outputMappings());
                stepOutputs.putAll(producedVars);
            }

            if (exec.extractedResponse() != null) {
                aggregatedOutputs.put(step.stepKey(), exec.extractedResponse());
            }

            stepViews.add(new WorkflowStepExecutionView(
                step.stepKey(),
                step.name(),
                step.httpMethod(),
                rendered.maskedUrl(),
                rendered.maskedBody(),
                true,
                false,
                exec.httpStatus(),
                exec.success(),
                exec.latencyMs(),
                exec.errorMessage(),
                exec.extractedResponse(),
                producedVars,
                exec.auditId()
            ));

            if (!exec.success()) {
                overallSuccess = false;
                lastFailure = exec;
                if (firstErrorMessage == null) {
                    firstErrorMessage = "步骤「" + step.name() + "」执行失败"
                        + (exec.errorMessage() != null ? "：" + exec.errorMessage() : "");
                }
                if (!Boolean.TRUE.equals(step.continueOnError())) {
                    break;
                }
            }
        }

        Object finalExtracted = aggregatedOutputs.size() > 1 ? aggregatedOutputs : lastExtractedData;
        return new MultiStepExecutionResult(
            overallSuccess,
            lastHttpStatus,
            finalExtracted,
            firstErrorMessage,
            totalLatencyMs,
            lastAuditId,
            maskedSlotValues,
            stepViews,
            lastFailure
        );
    }

    private boolean shouldExecuteStep(
        WorkflowStepPayload step,
        Map<String, Object> slotValues,
        Map<String, Object> stepOutputs
    ) {
        if (step.conditionSlotKey() == null || step.conditionSlotKey().isBlank()) {
            return true;
        }
        String key = step.conditionSlotKey().trim();
        Object actual = stepOutputs.containsKey(key) ? stepOutputs.get(key) : slotValues.get(key);
        if (step.conditionEquals() == null || step.conditionEquals().isBlank()) {
            if (actual == null) {
                return false;
            }
            if (actual instanceof Boolean bool) {
                return bool;
            }
            return !String.valueOf(actual).isBlank();
        }
        return actual != null && step.conditionEquals().trim().equalsIgnoreCase(String.valueOf(actual).trim());
    }

    private Map<String, Object> buildPreviewExtraVars(
        List<WorkflowStepPayload> allSteps,
        WorkflowStepPayload currentStep,
        Map<String, Object> existingOutputs
    ) {
        Map<String, Object> preview = new LinkedHashMap<>(existingOutputs);
        for (WorkflowStepPayload candidate : allSteps) {
            if (candidate == currentStep) {
                break;
            }
            if (candidate.outputMappings() != null) {
                for (String varName : candidate.outputMappings().keySet()) {
                    preview.putIfAbsent(varName, "<" + candidate.stepKey() + "." + varName + ">");
                }
            }
        }
        return preview;
    }

    private Map<String, Object> extractOutputVariables(
        TargetApiExecutor.TargetExecutionResult exec,
        Map<String, String> outputMappings
    ) {
        Map<String, Object> result = new LinkedHashMap<>();
        JsonNode extractedNode = exec.extractedResponse() == null
            ? null
            : objectMapper.valueToTree(exec.extractedResponse());

        for (Map.Entry<String, String> entry : outputMappings.entrySet()) {
            String varName = entry.getKey().trim();
            String path = entry.getValue();
            if (path == null || path.isBlank()) {
                continue;
            }
            Object val = null;
            if (extractedNode != null) {
                JsonNode hit = JsonPathExtractor.extractNode(objectMapper, extractedNode, path);
                if (hit != null && !hit.isMissingNode() && !hit.isNull()) {
                    val = objectMapper.treeToValue(hit, Object.class);
                }
            }
            if (val == null && exec.rawResponsePreview() != null && !exec.rawResponsePreview().isBlank()) {
                val = JsonPathExtractor.extract(objectMapper, exec.rawResponsePreview(), path);
            }
            if (val != null) {
                result.put(varName, val);
            }
        }
        return result;
    }

    /**
     * 多步工作流执行汇总结果。
     */
    public record MultiStepExecutionResult(
        boolean success,
        Integer lastHttpStatus,
        Object finalExtractedData,
        String errorMessage,
        int totalLatencyMs,
        Long lastAuditId,
        Map<String, Object> maskedSlotValues,
        List<WorkflowStepExecutionView> stepResults,
        TargetApiExecutor.TargetExecutionResult lastFailure
    ) {}
}
