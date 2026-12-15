package baosys.ai.infra.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 子系统密钥加密配置属性。
 */
@ConfigurationProperties(prefix = "baosys.ai.crypto")
public class AiCryptoProperties {

    private String masterKey = "";

    public String getMasterKey() {
        return masterKey;
    }

    public void setMasterKey(String masterKey) {
        this.masterKey = masterKey == null ? "" : masterKey.trim();
    }
}
