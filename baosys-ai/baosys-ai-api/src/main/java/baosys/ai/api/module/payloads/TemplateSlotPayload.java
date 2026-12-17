package baosys.ai.api.module.payloads;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 模板参数槽位配置载荷，用于定义引导反问顺序、校验规则、敏感保护、前置联动查询与交互小组件。
 */
public record TemplateSlotPayload(
    @NotBlank(message = "槽位键不能为空")
    @Size(max = 64, message = "槽位键不能超过 64 个字符")
    @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_]*$", message = "槽位键须以字母开头，仅允许字母、数字和下划线")
    String slotKey,

    @NotBlank(message = "槽位名称不能为空")
    @Size(max = 128, message = "槽位名称不能超过 128 个字符")
    String label,

    SlotValueType valueType,

    Boolean required,

    Integer askOrder,

    @Size(max = 1000, message = "抽取提示不能超过 1000 个字符")
    String extractHint,

    @Size(max = 500, message = "反问话术不能超过 500 个字符")
    String promptQuestion,

    Map<String, Object> validation,

    Object defaultValue,

    Boolean sensitive,

    Map<String, Object> lookupConfig,

    @Valid
    SlotWidgetConfig widgetConfig
) {
    public TemplateSlotPayload(
        String slotKey,
        String label,
        SlotValueType valueType,
        Boolean required,
        Integer askOrder,
        String extractHint,
        String promptQuestion,
        Map<String, Object> validation,
        Object defaultValue,
        Boolean sensitive,
        Map<String, Object> lookupConfig
    ) {
        this(
            slotKey,
            label,
            valueType,
            required,
            askOrder,
            extractHint,
            promptQuestion,
            validation,
            defaultValue,
            sensitive,
            lookupConfig,
            null
        );
    }
}
