package baosys.ai.api.module.payloads;

import java.util.Map;

/**
 * 模板在线调试（Dry-Run）请求：支持仅预览组装后的 HTTP 报文，或透传当前用户 JWT 发起真实调用。
 */
public record DryRunTemplateRequest(
    Long templateId,
    String templateCode,
    Map<String, Object> slotValues,
    Boolean executeHttp
) {}
