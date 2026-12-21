-- Phase 1: 支持 LangGraph 执行面（独立 schema: ai_runtime 供 Checkpointer 使用，扩展会话引擎绑定）

CREATE SCHEMA IF NOT EXISTS ai_runtime;

ALTER TABLE ai_conversation
    ADD COLUMN IF NOT EXISTS engine_type VARCHAR(32) NOT NULL DEFAULT 'LEGACY',
    ADD COLUMN IF NOT EXISTS thread_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS active_workflow_id BIGINT,
    ADD COLUMN IF NOT EXISTS active_workflow_version INTEGER;

UPDATE ai_conversation
SET thread_id = session_uuid
WHERE thread_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_ai_conversation_engine_thread
    ON ai_conversation (engine_type, thread_id);
