package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.SlotWidgetConfig;
import java.util.Map;

/**
 * 模板参数槽位响应模型。
 */
public record TemplateSlotResponse(
    long id,
    String slotKey,
    String label,
    SlotValueType valueType,
    boolean required,
    int askOrder,
    String extractHint,
    String promptQuestion,
    Map<String, Object> validation,
    Object defaultValue,
    boolean sensitive,
    Map<String, Object> lookupConfig,
    SlotWidgetConfig widgetConfig
) {}
