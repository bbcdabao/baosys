package baosys.ai.api.module.payloads;

/**
 * 对话流内嵌的槽位辅助输入小组件类型。
 */
public enum SlotWidgetType {
    /**
     * 按槽位数据类型、敏感标记及校验选项自动推导最合适的小组件。
     */
    AUTO,
    TEXT,
    PASSWORD,
    NUMBER,
    SWITCH,
    RADIO,
    SELECT,
    MULTI_SELECT,
    CHECKBOX_GROUP,
    TREE_SELECT,
    DATE,
    DATE_TIME
}
