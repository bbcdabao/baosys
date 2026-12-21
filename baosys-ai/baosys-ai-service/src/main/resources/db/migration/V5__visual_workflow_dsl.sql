-- Phase 4: 可视化工作流编排 AI 中台建表（独立 schema: ai）
-- 包含工作流定义、不可变发布版本快照（支持挂起会话版本锁定与一键回滚）以及运行审计轨迹表。

CREATE TABLE ai_workflow (
    id BIGSERIAL PRIMARY KEY,
    workflow_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    target_system_code VARCHAR(64) NOT NULL DEFAULT 'AI',
    exposure_mode VARCHAR(32) NOT NULL DEFAULT 'AUTO',
    sample_utterances_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    required_permission VARCHAR(128),
    draft_dsl_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    published_version INTEGER,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_workflow_code UNIQUE (workflow_code)
);

CREATE INDEX idx_ai_workflow_enabled_pub
    ON ai_workflow (enabled, published_version);

CREATE TABLE ai_workflow_version (
    id BIGSERIAL PRIMARY KEY,
    workflow_id BIGINT NOT NULL REFERENCES ai_workflow (id) ON DELETE CASCADE,
    version INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PUBLISHED',
    dsl_json JSONB NOT NULL,
    change_summary VARCHAR(500),
    published_by BIGINT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_workflow_version UNIQUE (workflow_id, version)
);

CREATE INDEX idx_ai_workflow_version_wf_ver
    ON ai_workflow_version (workflow_id, version DESC);

CREATE TABLE ai_workflow_run (
    id BIGSERIAL PRIMARY KEY,
    run_uuid VARCHAR(64) NOT NULL,
    workflow_id BIGINT REFERENCES ai_workflow (id) ON DELETE SET NULL,
    workflow_code VARCHAR(64) NOT NULL,
    workflow_version INTEGER NOT NULL DEFAULT 0,
    account_id BIGINT NOT NULL,
    conversation_id BIGINT REFERENCES ai_conversation (id) ON DELETE SET NULL,
    trace_id VARCHAR(128),
    dry_run BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL DEFAULT 'RUNNING',
    masked_input_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    masked_output_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    error_message TEXT,
    latency_ms INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at TIMESTAMPTZ,
    CONSTRAINT uk_ai_workflow_run_uuid UNIQUE (run_uuid)
);

CREATE INDEX idx_ai_workflow_run_wf_started
    ON ai_workflow_run (workflow_id, started_at DESC);

CREATE INDEX idx_ai_workflow_run_account_started
    ON ai_workflow_run (account_id, started_at DESC);

CREATE TABLE ai_workflow_node_run (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES ai_workflow_run (id) ON DELETE CASCADE,
    node_id VARCHAR(128) NOT NULL,
    node_type VARCHAR(32) NOT NULL,
    node_label VARCHAR(128),
    status VARCHAR(32) NOT NULL DEFAULT 'DONE',
    masked_output_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    error_message TEXT,
    latency_ms INTEGER NOT NULL DEFAULT 0,
    executed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_workflow_node_run_run_id
    ON ai_workflow_node_run (run_id, id ASC);
