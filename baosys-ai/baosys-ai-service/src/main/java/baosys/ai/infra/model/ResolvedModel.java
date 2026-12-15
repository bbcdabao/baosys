package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import java.util.Map;

/**
 * 经路由与解密后的运行时模型调用配置（禁止直接打印到日志）。
 */
public record ResolvedModel(
    long id,
    String providerCode,
    ModelType modelType,
    ModelProtocol protocol,
    String baseUrl,
    String modelName,
    String apiKey,
    Map<String, Object> capabilities,
    Map<String, Object> defaultParams
) {}
