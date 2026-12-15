package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import java.util.Map;

/**
 * 模型连通性探针上下文，包含解密后的临时凭据（禁止打印到日志）。
 */
public record ModelProbeContext(
    ModelType modelType,
    ModelProtocol protocol,
    String baseUrl,
    String modelName,
    String apiKey,
    Map<String, Object> capabilities,
    Map<String, Object> defaultParams
) {}
