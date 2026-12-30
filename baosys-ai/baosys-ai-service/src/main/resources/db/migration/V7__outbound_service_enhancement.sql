-- BaoSys AI 出站配置（原目标服务白名单）增强迁移脚本
-- 支持双模式寻址（STATIC_URL / SERVICE_DISCOVERY）、服务级加密静态头、外部响应协议适配、路径前缀护栏与探活路径

ALTER TABLE ai_target_service
    ALTER COLUMN base_url DROP NOT NULL;

ALTER TABLE ai_target_service
    ADD COLUMN route_mode VARCHAR(32) NOT NULL DEFAULT 'STATIC_URL',
    ADD COLUMN discovery_service_id VARCHAR(128),
    ADD COLUMN discovery_scheme VARCHAR(16) NOT NULL DEFAULT 'http',
    ADD COLUMN context_path VARCHAR(256),
    ADD COLUMN static_headers_ciphertext TEXT,
    ADD COLUMN static_headers_mask_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN response_protocol VARCHAR(32) NOT NULL DEFAULT 'BAOSYS_STANDARD',
    ADD COLUMN success_codes VARCHAR(128),
    ADD COLUMN allowed_path_prefixes_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN health_check_path VARCHAR(256),
    ADD COLUMN description VARCHAR(512);

ALTER TABLE ai_target_service
    ADD CONSTRAINT chk_ai_target_service_route_mode
        CHECK (
            (route_mode = 'STATIC_URL' AND base_url IS NOT NULL AND length(trim(base_url)) > 0)
            OR
            (route_mode = 'SERVICE_DISCOVERY'
                AND discovery_service_id IS NOT NULL
                AND length(trim(discovery_service_id)) > 0)
        );

CREATE INDEX idx_ai_invocation_audit_system_created
    ON ai_invocation_audit (target_system_code, created_at DESC);
