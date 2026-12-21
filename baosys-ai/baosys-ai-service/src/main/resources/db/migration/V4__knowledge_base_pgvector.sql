-- Phase 3: 企业知识库与权限隔离 RAG 建表（独立 schema: ai；自动探测 pgvector 扩展）

CREATE TABLE ai_knowledge_base (
    id BIGSERIAL PRIMARY KEY,
    kb_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    embedding_model_id BIGINT REFERENCES ai_model_provider (id) ON DELETE SET NULL,
    rerank_model_id BIGINT REFERENCES ai_model_provider (id) ON DELETE SET NULL,
    embedding_dim INTEGER,
    chunk_size INTEGER NOT NULL DEFAULT 600,
    chunk_overlap INTEGER NOT NULL DEFAULT 100,
    visibility_scope VARCHAR(32) NOT NULL DEFAULT 'ALL_AI_USERS',
    required_permission VARCHAR(128),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_knowledge_base_code UNIQUE (kb_code)
);

CREATE INDEX idx_ai_kb_enabled_scope
    ON ai_knowledge_base (enabled, visibility_scope, required_permission);

CREATE TABLE ai_kb_document (
    id BIGSERIAL PRIMARY KEY,
    knowledge_base_id BIGINT NOT NULL REFERENCES ai_knowledge_base (id) ON DELETE CASCADE,
    title VARCHAR(256) NOT NULL,
    file_name VARCHAR(256) NOT NULL,
    mime_type VARCHAR(128) NOT NULL DEFAULT 'text/plain',
    content_sha256 VARCHAR(64) NOT NULL,
    file_size_bytes BIGINT NOT NULL DEFAULT 0,
    storage_path VARCHAR(512),
    raw_text TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    error_message TEXT,
    chunk_count INTEGER NOT NULL DEFAULT 0,
    visibility_scope VARCHAR(32),
    required_permission VARCHAR(128),
    created_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_kb_document_kb_status
    ON ai_kb_document (knowledge_base_id, status, updated_at DESC);

CREATE TABLE ai_kb_chunk (
    id BIGSERIAL PRIMARY KEY,
    knowledge_base_id BIGINT NOT NULL REFERENCES ai_knowledge_base (id) ON DELETE CASCADE,
    document_id BIGINT NOT NULL REFERENCES ai_kb_document (id) ON DELETE CASCADE,
    chunk_index INTEGER NOT NULL,
    section_title VARCHAR(256),
    content TEXT NOT NULL,
    token_estimate INTEGER NOT NULL DEFAULT 0,
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    embedding_dim INTEGER,
    embedding_json JSONB,
    content_tsv TSVECTOR GENERATED ALWAYS AS (to_tsvector('simple', coalesce(section_title, '') || ' ' || content)) STORED,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ai_kb_chunk_doc_idx UNIQUE (document_id, chunk_index)
);

CREATE INDEX idx_ai_kb_chunk_kb_doc
    ON ai_kb_chunk (knowledge_base_id, document_id);

CREATE INDEX idx_ai_kb_chunk_tsv
    ON ai_kb_chunk USING GIN (content_tsv);

-- 若 PostgreSQL 已安装 pgvector 扩展（如 pgvector/pgvector:pg17），自动开启 vector 并追加原生向量列。
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'vector') THEN
        CREATE EXTENSION IF NOT EXISTS vector;
        ALTER TABLE ai_kb_chunk ADD COLUMN IF NOT EXISTS embedding_vec vector;
    END IF;
EXCEPTION
    WHEN insufficient_privilege OR undefined_file THEN
        RAISE NOTICE 'pgvector extension unavailable or insufficient privilege; falling back to JSONB embeddings and full-text hybrid search.';
END
$$;
