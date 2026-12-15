package baosys.ai.infra.http;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 子系统对外 HTTP 调用超时配置。
 */
@ConfigurationProperties(prefix = "baosys.ai.http")
public class AiHttpProperties {

    private int connectTimeoutMs = 10_000;
    private int readTimeoutMs = 30_000;

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }
}
