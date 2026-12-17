package baosys.ai.api.module.payloads;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 小组件选项或树形分组节点（支持单层选项与嵌套子节点）。
 */
public record WidgetOptionItem(
    @NotBlank(message = "选项值不能为空")
    @Size(max = 256, message = "选项值不能超过 256 个字符")
    String value,

    @NotBlank(message = "选项展示标签不能为空")
    @Size(max = 256, message = "选项展示标签不能超过 256 个字符")
    String label,

    @Size(max = 500, message = "选项说明不能超过 500 个字符")
    String description,

    List<@Valid WidgetOptionItem> children
) {
    public WidgetOptionItem(String value, String label) {
        this(value, label, null, null);
    }

    public WidgetOptionItem(String value, String label, String description) {
        this(value, label, description, null);
    }
}
