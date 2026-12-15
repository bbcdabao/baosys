package baosys.ai.infra.voice;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.infra.model.ResolvedModel;

/**
 * 语音合成（TTS）协议客户端 SPI。
 */
public interface TtsProviderClient {

    boolean supports(ModelProtocol protocol);

    SynthesizedAudio synthesize(ResolvedModel model, String text, String voice, String languageType);

    /**
     * 合成后的音频字节载荷与 MIME 类型。
     */
    record SynthesizedAudio(
        String audioBase64,
        String mimeType,
        String voiceUsed
    ) {}
}
