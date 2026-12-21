package baosys.ai.infra.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Python LangGraph 执行面（{@code baosys-ai-runtime}）连接与灰度切换配置。
 */
@ConfigurationProperties(prefix = "baosys.ai.runtime")
public class AiRuntimeProperties {

    private boolean enabled = false;
    private String baseUrl = "http://127.0.0.1:9093";
    private String internalToken = "";
    private int connectTimeoutMs = 5_000;
    private int readTimeoutMs = 120_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getInternalToken() {
        return internalToken;
    }

    public void setInternalToken(String internalToken) {
        this.internalToken = internalToken;
    }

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
