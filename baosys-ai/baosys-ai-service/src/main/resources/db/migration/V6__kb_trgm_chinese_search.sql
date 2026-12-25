-- V6: 增强企业知识库中文混合检索（自动探测并启用 pg_trgm GIN 索引，不可用时安全降级）
DO $$
BEGIN
    CREATE EXTENSION IF NOT EXISTS pg_trgm;
    CREATE INDEX IF NOT EXISTS idx_ai_kb_chunk_content_trgm
        ON ai_kb_chunk USING GIN (content gin_trgm_ops);
EXCEPTION
    WHEN OTHERS THEN
        RAISE NOTICE 'pg_trgm extension or GIN index skipped (%): falling back to bilingual token search', SQLERRM;
END $$;
