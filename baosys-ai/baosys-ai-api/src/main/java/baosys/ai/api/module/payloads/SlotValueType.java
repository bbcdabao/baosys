package baosys.ai.api.module.payloads;

/**
 * 模板参数槽位的数据类型。{@code PASSWORD} 类型强制标记为敏感字段。
 */
public enum SlotValueType {
    STRING,
    INTEGER,
    NUMBER,
    BOOLEAN,
    ENUM,
    STRING_ARRAY,
    PASSWORD
}
