package baosys.ai.infra.kb;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 企业知识库本地文档暂存与上传限制配置。
 */
@ConfigurationProperties(prefix = "baosys.ai.kb")
public class AiKnowledgeProperties {

    private String storageDir = "./data/kb-docs";
    private long maxFileSizeBytes = 15L * 1024L * 1024L;

    public String getStorageDir() {
        return storageDir;
    }

    public void setStorageDir(String storageDir) {
        this.storageDir = storageDir;
    }

    public long getMaxFileSizeBytes() {
        return maxFileSizeBytes;
    }

    public void setMaxFileSizeBytes(long maxFileSizeBytes) {
        this.maxFileSizeBytes = maxFileSizeBytes;
    }
}
