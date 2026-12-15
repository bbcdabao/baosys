-- BaoSys AI 子系统首版全量建表脚本（独立 schema: ai）

CREATE TABLE ai_model_provider (
    id BIGSERIAL PRIMARY KEY,
    provider_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    model_type VARCHAR(32) NOT NULL,
    protocol VARCHAR(64) NOT NULL,
    base_url VARCHAR(512) NOT NULL,
    model_name VARCHAR(128) NOT NULL,
    api_key_ciphertext TEXT,
    api_key_mask VARCHAR(64),
    capabilities_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    default_params_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    priority INTEGER NOT NULL DEFAULT 100,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_model_provider_code UNIQUE (provider_code)
);

CREATE UNIQUE INDEX uk_ai_model_provider_default_per_type
    ON ai_model_provider (model_type)
    WHERE is_default = TRUE;

CREATE INDEX idx_ai_model_provider_type_enabled
    ON ai_model_provider (model_type, enabled, priority);

CREATE TABLE ai_target_service (
    id BIGSERIAL PRIMARY KEY,
    service_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    system_code VARCHAR(64) NOT NULL,
    base_url VARCHAR(512) NOT NULL,
    default_auth_mode VARCHAR(32) NOT NULL DEFAULT 'USER_JWT_PASSTHROUGH',
    timeout_ms INTEGER NOT NULL DEFAULT 10000,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_target_service_code UNIQUE (service_code)
);

CREATE INDEX idx_ai_target_service_system
    ON ai_target_service (system_code, enabled);

CREATE TABLE ai_api_template (
    id BIGSERIAL PRIMARY KEY,
    template_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    target_system_code VARCHAR(64) NOT NULL,
    target_service_id BIGINT NOT NULL REFERENCES ai_target_service (id) ON DELETE RESTRICT,
    intent_description TEXT NOT NULL,
    sample_utterances_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    required_permission VARCHAR(128),
    http_method VARCHAR(16) NOT NULL,
    path_template VARCHAR(512) NOT NULL,
    query_template_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    headers_template_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    body_template TEXT,
    auth_mode VARCHAR(32) NOT NULL DEFAULT 'USER_JWT_PASSTHROUGH',
    collection_strategy VARCHAR(32) NOT NULL DEFAULT 'ONE_BY_ONE',
    risk_level VARCHAR(32) NOT NULL DEFAULT 'READ',
    confirm_required BOOLEAN NOT NULL DEFAULT FALSE,
    confirm_prompt_template TEXT,
    error_recovery_rules_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    response_extract_path VARCHAR(256),
    reply_mode VARCHAR(32) NOT NULL DEFAULT 'LLM_SUMMARY',
    answer_prompt TEXT,
    direct_reply_template TEXT,
    llm_model_id BIGINT REFERENCES ai_model_provider (id) ON DELETE SET NULL,
    tts_model_id BIGINT REFERENCES ai_model_provider (id) ON DELETE SET NULL,
    version INTEGER NOT NULL DEFAULT 1,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_api_template_code UNIQUE (template_code)
);

CREATE INDEX idx_ai_api_template_system_enabled
    ON ai_api_template (target_system_code, enabled);

CREATE TABLE ai_api_template_slot (
    id BIGSERIAL PRIMARY KEY,
    template_id BIGINT NOT NULL REFERENCES ai_api_template (id) ON DELETE CASCADE,
    slot_key VARCHAR(64) NOT NULL,
    label VARCHAR(128) NOT NULL,
    value_type VARCHAR(32) NOT NULL DEFAULT 'STRING',
    required BOOLEAN NOT NULL DEFAULT TRUE,
    ask_order INTEGER NOT NULL DEFAULT 10,
    extract_hint TEXT,
    prompt_question TEXT,
    validation_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    default_value_json JSONB,
    sensitive BOOLEAN NOT NULL DEFAULT FALSE,
    lookup_config_json JSONB,
    CONSTRAINT uk_ai_api_template_slot_key UNIQUE (template_id, slot_key)
);

CREATE INDEX idx_ai_api_template_slot_order
    ON ai_api_template_slot (template_id, ask_order);

CREATE TABLE ai_conversation (
    id BIGSERIAL PRIMARY KEY,
    session_uuid VARCHAR(64) NOT NULL,
    account_id BIGINT NOT NULL,
    source_system_code VARCHAR(64) NOT NULL DEFAULT 'AI',
    title VARCHAR(256),
    workflow_status VARCHAR(32) NOT NULL DEFAULT 'IDLE',
    active_template_id BIGINT REFERENCES ai_api_template (id) ON DELETE SET NULL,
    workflow_state_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_conversation_session_uuid UNIQUE (session_uuid)
);

CREATE INDEX idx_ai_conversation_account_updated
    ON ai_conversation (account_id, updated_at DESC);

CREATE TABLE ai_message (
    id BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES ai_conversation (id) ON DELETE CASCADE,
    role VARCHAR(32) NOT NULL,
    input_mode VARCHAR(16) NOT NULL DEFAULT 'TEXT',
    content TEXT NOT NULL,
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_message_conversation_created
    ON ai_message (conversation_id, created_at ASC);

CREATE TABLE ai_invocation_audit (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(128),
    account_id BIGINT NOT NULL,
    conversation_id BIGINT REFERENCES ai_conversation (id) ON DELETE SET NULL,
    template_id BIGINT REFERENCES ai_api_template (id) ON DELETE SET NULL,
    template_code VARCHAR(64) NOT NULL,
    target_system_code VARCHAR(64) NOT NULL,
    http_method VARCHAR(16) NOT NULL,
    resolved_url VARCHAR(1024) NOT NULL,
    masked_request_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    http_status INTEGER,
    success BOOLEAN NOT NULL DEFAULT FALSE,
    error_code VARCHAR(64),
    error_message TEXT,
    latency_ms INTEGER NOT NULL DEFAULT 0,
    llm_model_used VARCHAR(128),
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_invocation_audit_account_created
    ON ai_invocation_audit (account_id, created_at DESC);

CREATE INDEX idx_ai_invocation_audit_template_created
    ON ai_invocation_audit (template_code, created_at DESC);
