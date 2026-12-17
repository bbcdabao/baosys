package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.SlotWidgetType;
import baosys.ai.api.module.payloads.WidgetOptionItem;
import java.util.List;
import java.util.Map;

/**
 * 对话小组件中单个输入字段的运行时渲染描述（含静态或动态拉取的选项列表）。
 */
public record WorkflowWidgetField(
    String slotKey,
    String label,
    SlotValueType valueType,
    SlotWidgetType widgetType,
    boolean required,
    boolean sensitive,
    String placeholder,
    String helpText,
    Object defaultValue,
    Object currentValue,
    List<WidgetOptionItem> options,
    Map<String, Object> validation,
    boolean allowCustomInput,
    boolean includeParentValue
) {}
