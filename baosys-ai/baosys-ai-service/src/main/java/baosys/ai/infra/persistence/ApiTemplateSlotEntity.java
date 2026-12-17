package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.SlotValueType;

/**
 * {@code ai_api_template_slot} 表实体。
 */
public record ApiTemplateSlotEntity(
    long id,
    long templateId,
    String slotKey,
    String label,
    SlotValueType valueType,
    boolean required,
    int askOrder,
    String extractHint,
    String promptQuestion,
    String validationJson,
    String defaultValueJson,
    boolean sensitive,
    String lookupConfigJson,
    String widgetConfigJson
) {
    public ApiTemplateSlotEntity(
        long id,
        long templateId,
        String slotKey,
        String label,
        SlotValueType valueType,
        boolean required,
        int askOrder,
        String extractHint,
        String promptQuestion,
        String validationJson,
        String defaultValueJson,
        boolean sensitive,
        String lookupConfigJson
    ) {
        this(
            id,
            templateId,
            slotKey,
            label,
            valueType,
            required,
            askOrder,
            extractHint,
            promptQuestion,
            validationJson,
            defaultValueJson,
            sensitive,
            lookupConfigJson,
            null
        );
    }
}
