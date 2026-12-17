package baosys.ai.api.module.responses;

import java.util.List;

/**
 * 当前对话轮次应当在消息流底部渲染的交互式辅助输入小组件。
 */
public record WorkflowActiveWidget(
    String mode,
    String title,
    String description,
    String submitLabel,
    List<WorkflowWidgetField> fields
) {}
