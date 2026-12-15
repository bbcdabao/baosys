package baosys.ai.infra.voice;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.infra.model.ResolvedModel;

/**
 * 语音识别（ASR）协议客户端 SPI。
 */
public interface AsrProviderClient {

    boolean supports(ModelProtocol protocol);

    String transcribe(ResolvedModel model, byte[] audioBytes, String audioFormat, String filename);
}
