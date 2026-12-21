package baosys.ai.infra.runtime;

import baosys.ai.infra.model.ResolvedModel;
import java.util.Map;

/**
 * 下发至 {@code baosys-ai-runtime} 的单次请求模型调用配置（绝不在日志中输出或持久化）。
 */
public record RuntimeModelPayload(
    long id,
    String providerCode,
    String protocol,
    String baseUrl,
    String modelName,
    String apiKey,
    Map<String, Object> defaultParams
) {

    /**
     * 将已解密的 {@link ResolvedModel} 转换为执行面请求载荷。
     */
    public static RuntimeModelPayload from(ResolvedModel model) {
        return new RuntimeModelPayload(
            model.id(),
            model.providerCode(),
            model.protocol() == null ? "OPENAI_COMPATIBLE" : model.protocol().name(),
            model.baseUrl(),
            model.modelName(),
            model.apiKey() == null ? "" : model.apiKey(),
            model.defaultParams() == null ? Map.of() : model.defaultParams()
        );
    }

    @Override
    public String toString() {
        return "RuntimeModelPayload[id=" + id
            + ", providerCode=" + providerCode
            + ", modelName=" + modelName
            + ", apiKey=***]";
    }
}
