package baosys.ai.infra.model;

import baosys.ai.api.module.responses.ModelTestResponse;
import baosys.ai.app.error.AiBusinessException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 按协议类型路由模型探测请求到对应的适配器实现。
 */
@Component
public class ModelProbeRouter {

    private final List<ModelProbeAdapter> adapters;

    public ModelProbeRouter(List<ModelProbeAdapter> adapters) {
        this.adapters = List.copyOf(adapters);
    }

    public ModelTestResponse probe(ModelProbeContext context) {
        for (ModelProbeAdapter adapter : adapters) {
            if (adapter.supports(context.protocol())) {
                return adapter.probe(context);
            }
        }
        throw new AiBusinessException(
            HttpStatus.BAD_REQUEST,
            "AI_400_003",
            "暂不支持的模型协议: " + context.protocol()
        );
    }
}
