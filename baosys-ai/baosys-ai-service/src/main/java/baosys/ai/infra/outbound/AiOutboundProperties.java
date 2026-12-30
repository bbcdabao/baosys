package baosys.ai.infra.outbound;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 出站配置与服务发现适配属性。
 */
@ConfigurationProperties(prefix = "baosys.ai.outbound")
public class AiOutboundProperties {

    private int probeTimeoutMs = 5_000;
    private Map<String, String> discoveryOverrides = new LinkedHashMap<>();

    public int getProbeTimeoutMs() {
        return probeTimeoutMs;
    }

    public void setProbeTimeoutMs(int probeTimeoutMs) {
        this.probeTimeoutMs = Math.max(1_000, Math.min(probeTimeoutMs, 15_000));
    }

    public Map<String, String> getDiscoveryOverrides() {
        return discoveryOverrides;
    }

    public void setDiscoveryOverrides(Map<String, String> discoveryOverrides) {
        this.discoveryOverrides = discoveryOverrides == null
            ? new LinkedHashMap<>()
            : new LinkedHashMap<>(discoveryOverrides);
    }
}
