package baosys.ai.api.module.responses;

import java.util.List;

/**
 * 工作流 DSL 静态完整性与安全校验结果。
 */
public record WorkflowValidationResponse(
    boolean valid,
    String effectiveExposureMode,
    int nodeCount,
    int edgeCount,
    List<String> errors,
    List<String> warnings
) {}
