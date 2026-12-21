package baosys.ai.infra.runtime;

/**
 * 从 {@code baosys-ai-runtime} 实时接收的单条 SSE 事件帧。
 */
public record RuntimeStreamEvent(
    String event,
    String dataJson
) {}
