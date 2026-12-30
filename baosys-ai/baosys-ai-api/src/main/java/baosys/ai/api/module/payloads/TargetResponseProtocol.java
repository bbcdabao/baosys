package baosys.ai.api.module.payloads;

/**
 * 下游出站服务的响应成功判定协议。
 */
public enum TargetResponseProtocol {
    /**
     * BaoSys 标准协议：HTTP 2xx 且（响应无字符串 code 字段，或 code == "SUCCESS"）。
     */
    BAOSYS_STANDARD,

    /**
     * 纯 HTTP 状态码协议：仅按 HTTP 2xx 判成功，适配标准 RESTful / 外部 SaaS / Webhook。
     */
    HTTP_STATUS_ONLY,

    /**
     * 自定义业务成功码：HTTP 2xx 且顶层 code 字段命中配置的成功码集合（如 0,200,OK）。
     */
    CUSTOM_SUCCESS_CODE
}
