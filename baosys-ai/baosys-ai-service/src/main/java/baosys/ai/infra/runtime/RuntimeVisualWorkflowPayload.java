package baosys.ai.infra.runtime;

import java.util.List;
import java.util.Map;

/**
 * 经权限前置过滤且锁定不可变发布版本号的可视化工作流目录项（下发至 {@code baosys-ai-runtime}）。
 */
public record RuntimeVisualWorkflowPayload(
    long id,
    String workflowCode,
    String name,
    String description,
    String targetSystemCode,
    String exposureMode,
    int version,
    List<String> sampleUtterances,
    Map<String, Object> dsl
) {}
