package baosys.ai.api.module.payloads;

/**
 * 下游目标服务的认证传递模式。
 */
public enum TargetAuthMode {
    USER_JWT_PASSTHROUGH,
    STATIC_HEADER,
    NONE
}
