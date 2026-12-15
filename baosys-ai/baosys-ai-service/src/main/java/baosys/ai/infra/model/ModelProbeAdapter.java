package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.responses.ModelTestResponse;

/**
 * 模型协议探测适配器 SPI，用于扩展不同厂商协议的连通性与能力探测。
 */
public interface ModelProbeAdapter {

    boolean supports(ModelProtocol protocol);

    ModelTestResponse probe(ModelProbeContext context);
}
