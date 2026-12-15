package baosys.ai.api.module.payloads;

/**
 * 模型接入协议类型，用于路由到对应的协议适配器。
 */
public enum ModelProtocol {
    OPENAI_COMPATIBLE,
    DASHSCOPE_CHAT_AUDIO,
    DASHSCOPE_QWEN_TTS,
    OPENAI_WHISPER,
    OPENAI_AUDIO_SPEECH,
    BROWSER_WEB_SPEECH
}
