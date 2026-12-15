package baosys.ai.api.module.contract;

import baosys.ai.api.module.payloads.TtsSynthesizeRequest;
import baosys.ai.api.module.responses.TtsSynthesizeResponse;
import baosys.ai.api.module.responses.VoiceCapabilitiesResponse;
import baosys.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 语音能力探测与语音合成（TTS）契约。
 */
public interface VoiceApi {

    String PREFIX = "/v1/voice";

    @GetMapping("/capabilities")
    ApiResponse<VoiceCapabilitiesResponse> capabilities();

    @PostMapping("/tts")
    ApiResponse<TtsSynthesizeResponse> synthesize(@Valid @RequestBody TtsSynthesizeRequest request);
}
