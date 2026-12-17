package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.TtsSynthesizeRequest;
import baosys.ai.api.module.responses.AsrTranscribeResponse;
import baosys.ai.api.module.responses.TtsSynthesizeResponse;
import baosys.ai.api.module.responses.VoiceCapabilitiesResponse;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.voice.AsrProviderClient;
import baosys.ai.infra.voice.TtsProviderClient;
import baosys.ai.infra.voice.VoiceTextSanitizer;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 语音识别（ASR）与语音合成（TTS）统一编排服务，屏蔽不同厂商协议差异并支持浏览器原生兜底。
 */
@Service
public class VoiceAppService {

    private static final int MAX_AUDIO_BYTES = 15 * 1024 * 1024;
    private static final int MAX_TTS_SEGMENT_CHARS = 240;
    private static final Set<String> ALLOWED_AUDIO_FORMATS = Set.of(
        "wav", "mp3", "webm", "ogg", "m4a", "flac"
    );

    private final ModelRoutingService modelRoutingService;
    private final List<AsrProviderClient> asrClients;
    private final List<TtsProviderClient> ttsClients;

    public VoiceAppService(
        ModelRoutingService modelRoutingService,
        List<AsrProviderClient> asrClients,
        List<TtsProviderClient> ttsClients
    ) {
        this.modelRoutingService = modelRoutingService;
        this.asrClients = List.copyOf(asrClients);
        this.ttsClients = List.copyOf(ttsClients);
    }

    public VoiceCapabilitiesResponse capabilities() {
        Optional<ResolvedModel> asrOpt = modelRoutingService.findModel(ModelType.ASR, null, null);
        Optional<ResolvedModel> ttsOpt = modelRoutingService.findModel(ModelType.TTS, null, null);

        String asrMode = asrOpt.map(m -> m.protocol() == ModelProtocol.BROWSER_WEB_SPEECH ? "BROWSER" : "SERVER")
            .orElse("BROWSER");
        String ttsMode = ttsOpt.map(m -> m.protocol() == ModelProtocol.BROWSER_WEB_SPEECH ? "BROWSER" : "SERVER")
            .orElse("BROWSER");

        String defaultVoice = ttsOpt
            .map(m -> m.defaultParams() == null ? null : m.defaultParams().get("voice"))
            .map(String::valueOf)
            .orElse("Cherry");

        return new VoiceCapabilitiesResponse(
            true,
            asrMode,
            asrOpt.map(ResolvedModel::modelName).orElse("browser-web-speech"),
            true,
            ttsMode,
            ttsOpt.map(ResolvedModel::modelName).orElse("browser-web-speech"),
            defaultVoice
        );
    }

    public AsrTranscribeResponse transcribe(
        byte[] audioBytes,
        String audioFormat,
        String filename,
        Long asrModelId
    ) {
        if (audioBytes == null || audioBytes.length == 0) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_401", "上传的音频文件不能为空");
        }
        if (audioBytes.length > MAX_AUDIO_BYTES) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_402", "音频文件大小不能超过 15MB");
        }
        String normalizedFormat = resolveAudioFormat(audioFormat, filename);
        if (!ALLOWED_AUDIO_FORMATS.contains(normalizedFormat)) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_403",
                "不支持的音频格式: " + normalizedFormat
            );
        }

        ResolvedModel model = modelRoutingService.requireModel(ModelType.ASR, asrModelId, null);
        if (model.protocol() == ModelProtocol.BROWSER_WEB_SPEECH) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_404",
                "当前默认 ASR 为浏览器原生模式，请直接在浏览器端完成语音识别"
            );
        }

        AsrProviderClient client = asrClients.stream()
            .filter(c -> c.supports(model.protocol()))
            .findFirst()
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_405",
                "不支持的 ASR 协议: " + model.protocol()
            ));

        long startedAt = System.nanoTime();
        String text = client.transcribe(model, audioBytes, normalizedFormat, filename);
        int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
        return new AsrTranscribeResponse(text, model.modelName(), latencyMs);
    }

    public TtsSynthesizeResponse synthesize(TtsSynthesizeRequest request) {
        String spokenText = VoiceTextSanitizer.sanitizeForSpeech(request.text());
        if (spokenText.isEmpty()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_406", "待合成的有效朗读文本为空");
        }

        Optional<ResolvedModel> modelOpt = modelRoutingService.findModel(
            ModelType.TTS,
            request.ttsModelId(),
            null
        );
        if (modelOpt.isEmpty() || modelOpt.get().protocol() == ModelProtocol.BROWSER_WEB_SPEECH) {
            return new TtsSynthesizeResponse(
                true,
                spokenText,
                null,
                null,
                "browser-web-speech",
                null,
                0
            );
        }

        ResolvedModel model = modelOpt.get();
        TtsProviderClient client = requireTtsClient(model);
        String capped = spokenText.length() <= 550 ? spokenText : spokenText.substring(0, 550);

        long startedAt = System.nanoTime();
        TtsProviderClient.SynthesizedAudio audio = client.synthesize(
            model,
            capped,
            request.voice(),
            request.languageType()
        );
        int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
        return new TtsSynthesizeResponse(
            false,
            capped,
            audio.audioBase64(),
            audio.mimeType(),
            model.modelName(),
            audio.voiceUsed(),
            latencyMs
        );
    }

    /**
     * 将长文本按标点切分为短句并逐句合成推送，大幅降低前端首音延迟。
     */
    public void synthesizeStream(TtsSynthesizeRequest request, Consumer<StreamAudioChunk> onChunk) {
        List<String> sentences = VoiceTextSanitizer.splitSentences(request.text(), MAX_TTS_SEGMENT_CHARS);
        if (sentences.isEmpty()) {
            return;
        }
        Optional<ResolvedModel> modelOpt = modelRoutingService.findModel(
            ModelType.TTS,
            request.ttsModelId(),
            null
        );
        if (modelOpt.isEmpty() || modelOpt.get().protocol() == ModelProtocol.BROWSER_WEB_SPEECH) {
            onChunk.accept(new StreamAudioChunk(0, true, String.join(" ", sentences), null, null, null));
            return;
        }
        ResolvedModel model = modelOpt.get();
        TtsProviderClient client = requireTtsClient(model);
        for (int i = 0; i < sentences.size(); i++) {
            String segment = sentences.get(i);
            TtsProviderClient.SynthesizedAudio audio = client.synthesize(
                model,
                segment,
                request.voice(),
                request.languageType()
            );
            onChunk.accept(new StreamAudioChunk(
                i,
                false,
                segment,
                audio.audioBase64(),
                audio.mimeType(),
                audio.voiceUsed()
            ));
        }
    }

    private TtsProviderClient requireTtsClient(ResolvedModel model) {
        return ttsClients.stream()
            .filter(c -> c.supports(model.protocol()))
            .findFirst()
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_407",
                "不支持的 TTS 协议: " + model.protocol()
            ));
    }

    private static String resolveAudioFormat(String explicitFormat, String filename) {
        if (explicitFormat != null && !explicitFormat.isBlank()) {
            return explicitFormat.trim().toLowerCase();
        }
        if (filename != null) {
            int dot = filename.lastIndexOf('.');
            if (dot >= 0 && dot < filename.length() - 1) {
                return filename.substring(dot + 1).trim().toLowerCase();
            }
        }
        return "wav";
    }

    /**
     * 流式音频切片载荷。
     */
    public record StreamAudioChunk(
        int index,
        boolean useBrowserFallback,
        String text,
        String audioBase64,
        String mimeType,
        String voiceUsed
    ) {}
}
