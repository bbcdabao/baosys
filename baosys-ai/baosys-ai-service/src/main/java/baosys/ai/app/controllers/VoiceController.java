package baosys.ai.app.controllers;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.app.services.VoiceAppService;
import baosys.ai.api.module.contract.VoiceApi;
import baosys.ai.api.module.payloads.TtsSynthesizeRequest;
import baosys.ai.api.module.responses.AsrTranscribeResponse;
import baosys.ai.api.module.responses.TtsSynthesizeResponse;
import baosys.ai.api.module.responses.VoiceCapabilitiesResponse;
import baosys.common.api.ApiResponse;
import baosys.common.concurrent.MdcTaskDecorator;
import baosys.common.web.TraceIds;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 双向语音能力控制器（ASR 上传识别 + TTS 同步/分句流式合成）。
 */
@RestController
@RequestMapping(VoiceApi.PREFIX)
public class VoiceController implements VoiceApi {

    private static final Logger LOG = LoggerFactory.getLogger(VoiceController.class);
    private static final long TTS_STREAM_TIMEOUT_MS = 120_000L;
    private static final MdcTaskDecorator MDC_DECORATOR = new MdcTaskDecorator();

    private final VoiceAppService voiceAppService;

    public VoiceController(VoiceAppService voiceAppService) {
        this.voiceAppService = voiceAppService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use') or hasAuthority('AI:model:manage')")
    public ApiResponse<VoiceCapabilitiesResponse> capabilities() {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(voiceAppService.capabilities(), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use') or hasAuthority('AI:model:manage')")
    public ApiResponse<TtsSynthesizeResponse> synthesize(TtsSynthesizeRequest request) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(voiceAppService.synthesize(request), TraceIds.current());
    }

    /**
     * 接收浏览器录制上传的音频（WAV/MP3/WebM 等）并调用配置的 ASR 模型转写为文本。
     */
    @PostMapping(path = "/asr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('AI:chat:use') or hasAuthority('AI:model:manage')")
    public ApiResponse<AsrTranscribeResponse> transcribe(
        @RequestParam("file") MultipartFile file,
        @RequestParam(name = "format", required = false) String format,
        @RequestParam(name = "asrModelId", required = false) Long asrModelId
    ) {
        CurrentAccount.requireAccountId();
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_401", "读取上传音频失败");
        }
        return ApiResponse.success(
            voiceAppService.transcribe(bytes, format, file.getOriginalFilename(), asrModelId),
            TraceIds.current()
        );
    }

    /**
     * 纯 Servlet {@link SseEmitter} 分句流式语音合成端点。
     */
    @PostMapping(path = "/tts/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('AI:chat:use') or hasAuthority('AI:model:manage')")
    public SseEmitter synthesizeStream(@Valid @RequestBody TtsSynthesizeRequest request) {
        CurrentAccount.requireAccountId();
        String traceId = TraceIds.current();
        SseEmitter emitter = new SseEmitter(TTS_STREAM_TIMEOUT_MS);

        Thread.ofVirtual().name("ai-tts-sse").start(MDC_DECORATOR.decorate(() -> {
            try {
                voiceAppService.synthesizeStream(request, chunk -> {
                    try {
                        emitter.send(SseEmitter.event().name("audio_chunk").data(chunk));
                    } catch (IOException ex) {
                        throw new IllegalStateException("Client disconnected during TTS stream", ex);
                    }
                });
                emitter.send(SseEmitter.event().name("done").data(Map.of("ok", true)));
                emitter.complete();
            } catch (AiBusinessException ex) {
                sendError(emitter, ex.getCode(), ex.getMessage(), traceId);
            } catch (Exception ex) {
                LOG.debug("TTS stream ended with error, traceId={}", traceId, ex);
                sendError(emitter, "AI_502_201", "流式语音合成中断", traceId);
            }
        }));
        return emitter;
    }

    private static void sendError(SseEmitter emitter, String code, String message, String traceId) {
        try {
            emitter.send(SseEmitter.event().name("error").data(Map.of(
                "code", code,
                "message", message == null ? "语音合成失败" : message,
                "traceId", traceId == null ? "" : traceId
            )));
            emitter.complete();
        } catch (IOException ignored) {
            emitter.completeWithError(ignored);
        }
    }
}
