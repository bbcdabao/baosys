package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 小组件远程 REST 动态数据源配置（严格走白名单目标服务并透传用户 JWT）。
 */
public record WidgetRemoteSourceConfig(
    Long targetServiceId,

    @NotBlank(message = "动态数据源路径不能为空")
    @Size(max = 512, message = "动态数据源路径不能超过 512 个字符")
    String path,

    HttpMethodType httpMethod,

    @Size(max = 256, message = "列表提取路径不能超过 256 个字符")
    String itemsPath,

    @NotBlank(message = "选项值字段路径不能为空")
    @Size(max = 128, message = "选项值字段路径不能超过 128 个字符")
    String valueField,

    @Size(max = 128, message = "选项标签字段路径不能超过 128 个字符")
    String labelField,

    @Size(max = 128, message = "选项说明字段路径不能超过 128 个字符")
    String descriptionField,

    @Size(max = 128, message = "子节点列表字段路径不能超过 128 个字符")
    String childrenPath,

    @Size(max = 128, message = "子节点值字段路径不能超过 128 个字符")
    String childValueField,

    @Size(max = 128, message = "子节点标签字段路径不能超过 128 个字符")
    String childLabelField,

    Boolean includeParentValue
) {}
