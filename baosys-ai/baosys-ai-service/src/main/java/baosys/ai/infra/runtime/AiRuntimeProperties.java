package baosys.ai.infra.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Python LangGraph 执行面（{@code baosys-ai-runtime}）内网连接配置。
 */
@ConfigurationProperties(prefix = "baosys.ai.runtime")
public class AiRuntimeProperties {

    private String baseUrl = "http://127.0.0.1:9093";
    private String internalToken = "";
    private int connectTimeoutMs = 5_000;
    private int readTimeoutMs = 120_000;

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
