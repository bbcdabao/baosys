package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.HttpMethodType;
import java.util.Map;

/**
 * 多 RESTful 接口工作流中单个步骤的执行明细视图（所有敏感参数均已脱敏）。
 */
public record WorkflowStepExecutionView(
    String stepKey,
    String name,
    HttpMethodType httpMethod,
    String maskedUrl,
    String maskedBody,
    boolean executed,
    boolean skipped,
    Integer httpStatus,
    boolean success,
    int latencyMs,
    String errorMessage,
    Object extractedData,
    Map<String, Object> outputVariables,
    Long auditId
) {}
