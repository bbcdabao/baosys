package baosys.ai.api.module.payloads;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 槽位交互小组件配置，支持静态选项、远程 REST 动态数据源与微表单组合。
 */
public record SlotWidgetConfig(
    SlotWidgetType widgetType,

    @Size(max = 256, message = "输入占位提示不能超过 256 个字符")
    String placeholder,

    @Size(max = 500, message = "辅助提示文案不能超过 500 个字符")
    String helpText,

    List<@Valid WidgetOptionItem> options,

    @Valid
    WidgetRemoteSourceConfig remoteSource,

    Boolean allowCustomInput,

    Boolean groupInMiniForm
) {}
