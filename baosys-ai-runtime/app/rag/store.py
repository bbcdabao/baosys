"""Permission-prefiltered hybrid knowledge store (PostgreSQL pgvector + FTS RRF, and in-memory test store)."""

from __future__ import annotations

import json
import logging
import math
import re
import time
from dataclasses import dataclass, field
from typing import Any, Protocol

from app.rag.chunker import ChunkItem, split_text_chunks
from app.rag.embedding import EmbeddingClient, HttpEmbeddingClient, HttpRerankClient, RerankClient
from app.rag.parser import parse_document_text
from app.schemas.chat import RuntimeModelConfig

logger = logging.getLogger(__name__)

_ASCII_TOKEN_RE = re.compile(r"[a-z0-9_.-]{2,}")
_CJK_SEG_RE = re.compile(r"[\u4e00-\u9fff]{2,}")
_CJK_SPLIT_STOP_RE = re.compile(
    r"(?:请问|请帮我|帮我|一下|是什么|有哪些|怎么|如何|多少|是否|可以|需要|为什么|哪里|的|了|吗|呢|吧|啊|和|与|及|在|对)"
)


def extract_search_tokens(query: str, max_tokens: int = 8) -> list[str]:
    """Extract bilingual (ASCII + CJK phrase/bigram) search tokens for Chinese-friendly recall."""
    cleaned = (query or "").strip().lower()
    if not cleaned:
        return []
    tokens: list[str] = []
    seen: set[str] = set()

    def _add(tok: str) -> None:
        t = tok.strip()
        if len(t) >= 2 and t not in seen and len(tokens) < max_tokens:
            seen.add(t)
            tokens.append(t)

    for word in _ASCII_TOKEN_RE.findall(cleaned):
        _add(word)

    for seg in _CJK_SEG_RE.findall(cleaned):
        sub_phrases = [p for p in _CJK_SPLIT_STOP_RE.split(seg) if len(p) >= 2]
        if not sub_phrases:
            sub_phrases = [seg]
        for phrase in sub_phrases:
            if len(phrase) <= 4:
                _add(phrase)
            else:
                _add(phrase[:4])
                for i in range(0, len(phrase) - 1, 2):
                    if i + 2 <= len(phrase):
                        _add(phrase[i : i + 2])
                if len(phrase) >= 2:
                    _add(phrase[-2:])

    if not tokens:
        tokens.append(cleaned)
    return tokens


def _cosine_similarity(a: list[float], b: list[float]) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=False))
    norm_a = math.sqrt(sum(x * x for x in a))
    norm_b = math.sqrt(sum(y * y for y in b))
    if norm_a == 0.0 or norm_b == 0.0:
        return 0.0
    return dot / (norm_a * norm_b)


def _is_visible(
    scope: str | None,
    required_permission: str | None,
    owner_id: int,
    account_id: int,
    permissions: set[str],
) -> bool:
    if not scope or scope == "ALL_AI_USERS":
        return True
    if scope == "OWNER_ONLY":
        return owner_id == account_id
    if scope == "PERMISSION_REQUIRED":
        return bool(required_permission and required_permission.strip() in permissions)
    return False


@dataclass(slots=True)
class CandidateChunk:
    """Retrieved chunk candidate prior to RRF / rerank."""

    chunk_id: int
    kb_id: int
    kb_name: str
    document_id: int
    document_title: str
    chunk_index: int
    section_title: str | None
    content: str
    score: float


class KnowledgeStore(Protocol):
    """Protocol implemented by PostgresKnowledgeStore and InMemoryKnowledgeStore."""

    async def save_document_chunks(
        self,
        *,
        knowledge_base_id: int,
        document_id: int,
        chunks: list[ChunkItem],
        embeddings: list[list[float]] | None,
    ) -> int | None: ...

    async def hybrid_search(
        self,
        *,
        query: str,
        account_id: int,
        permissions: list[str],
        knowledge_base_ids: list[int],
        top_k: int,
        query_vector: list[float] | None,
    ) -> tuple[str, list[CandidateChunk]]: ...


class PostgresKnowledgeStore:
    """Production store targeting PostgreSQL `ai` schema with automatic pgvector detection."""

    def __init__(self, database_url: str, ai_schema: str = "ai") -> None:
        self._database_url = database_url
        self._ai_schema = ai_schema
        self._pool: Any = None
        self._has_pgvector_column: bool = False
        self._has_pg_trgm: bool = False

    async def start(self) -> None:
        if not self._database_url.strip():
            return
        from psycopg_pool import AsyncConnectionPool

        self._pool = AsyncConnectionPool(
            conninfo=self._database_url,
            min_size=1,
            max_size=8,
            open=False,
            kwargs={
                "autocommit": True,
                "prepare_threshold": 0,
                "options": f"-c search_path={self._ai_schema},public",
            },
        )
        await self._pool.open()
        async with self._pool.connection() as conn:
            async with conn.cursor() as cur:
                await cur.execute(
                    """
                    SELECT EXISTS (
                        SELECT 1 FROM information_schema.columns
                        WHERE table_schema = %s
                          AND table_name = 'ai_kb_chunk'
                          AND column_name = 'embedding_vec'
                    )
                    """,
                    (self._ai_schema,),
                )
                row = await cur.fetchone()
                self._has_pgvector_column = bool(row and row[0])
                await cur.execute(
                    "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm')"
                )
                trgm_row = await cur.fetchone()
                self._has_pg_trgm = bool(trgm_row and trgm_row[0])
        logger.info(
            "Initialized PostgresKnowledgeStore schema=%s pgvector=%s pg_trgm=%s",
            self._ai_schema,
            self._has_pgvector_column,
            self._has_pg_trgm,
        )

    async def stop(self) -> None:
        if self._pool is not None:
            await self._pool.close()
            self._pool = None

    async def save_document_chunks(
        self,
        *,
        knowledge_base_id: int,
        document_id: int,
        chunks: list[ChunkItem],
        embeddings: list[list[float]] | None,
    ) -> int | None:
        if self._pool is None:
            raise RuntimeError("PostgresKnowledgeStore database pool is not configured")

        dim = len(embeddings[0]) if embeddings and embeddings[0] else None
        async with self._pool.connection() as conn:
            async with conn.transaction():
                async with conn.cursor() as cur:
                    await cur.execute(
                        "DELETE FROM ai_kb_chunk WHERE document_id = %s",
                        (document_id,),
                    )
                    for i, chunk in enumerate(chunks):
                        vec = embeddings[i] if embeddings and i < len(embeddings) else None
                        vec_json = json.dumps(vec) if vec else None
                        if self._has_pgvector_column and vec is not None:
                            vec_literal = "[" + ",".join(f"{x:.6f}" for x in vec) + "]"
                            await cur.execute(
                                """
                                INSERT INTO ai_kb_chunk (
                                    knowledge_base_id, document_id, chunk_index, section_title,
                                    content, token_estimate, metadata_json, embedding_dim,
                                    embedding_json, embedding_vec
                                ) VALUES (%s, %s, %s, %s, %s, %s, '{}'::jsonb, %s, %s::jsonb, %s::vector)
                                """,
                                (
                                    knowledge_base_id,
                                    document_id,
                                    chunk.chunk_index,
                                    chunk.section_title,
                                    chunk.content,
                                    chunk.token_estimate,
                                    dim,
                                    vec_json,
                                    vec_literal,
                                ),
                            )
                        else:
                            await cur.execute(
                                """
                                INSERT INTO ai_kb_chunk (
                                    knowledge_base_id, document_id, chunk_index, section_title,
                                    content, token_estimate, metadata_json, embedding_dim, embedding_json
                                ) VALUES (%s, %s, %s, %s, %s, %s, '{}'::jsonb, %s, %s::jsonb)
                                """,
                                (
                                    knowledge_base_id,
                                    document_id,
                                    chunk.chunk_index,
                                    chunk.section_title,
                                    chunk.content,
                                    chunk.token_estimate,
                                    dim,
                                    vec_json,
                                ),
                            )

                    await cur.execute(
                        """
                        UPDATE ai_kb_document
                        SET status = 'READY', error_message = NULL, chunk_count = %s, updated_at = NOW()
                        WHERE id = %s
                        """,
                        (len(chunks), document_id),
                    )
                    if dim is not None:
                        await cur.execute(
                            "UPDATE ai_knowledge_base SET embedding_dim = %s, updated_at = NOW() WHERE id = %s",
                            (dim, knowledge_base_id),
                        )
        return dim

    async def hybrid_search(
        self,
        *,
        query: str,
        account_id: int,
        permissions: list[str],
        knowledge_base_ids: list[int],
        top_k: int,
        query_vector: list[float] | None,
    ) -> tuple[str, list[CandidateChunk]]:
        if self._pool is None or not query.strip():
            return "EMPTY", []

        perm_list = list(permissions or [])
        kb_filter = list(knowledge_base_ids or [])
        limit = max(top_k * 4, 20)

        # Strict SQL pre-filtering on BOTH knowledge base and document visibility scopes.
        auth_where = """
            kb.enabled = TRUE
            AND d.status = 'READY'
            AND (
                kb.visibility_scope = 'ALL_AI_USERS'
                OR (kb.visibility_scope = 'OWNER_ONLY' AND kb.created_by = %s)
                OR (kb.visibility_scope = 'PERMISSION_REQUIRED' AND kb.required_permission = ANY(%s))
            )
            AND (
                d.visibility_scope IS NULL
                OR d.visibility_scope = 'ALL_AI_USERS'
                OR (d.visibility_scope = 'OWNER_ONLY' AND d.created_by = %s)
                OR (d.visibility_scope = 'PERMISSION_REQUIRED' AND d.required_permission = ANY(%s))
            )
        """
        kb_clause = " AND kb.id = ANY(%s)" if kb_filter else ""

        vector_hits: list[CandidateChunk] = []
        fts_hits: list[CandidateChunk] = []
        engine = "PG_FTS"

        async with self._pool.connection() as conn:
            async with conn.cursor() as cur:
                # 1. Dense vector retrieval (pgvector native or JSONB cosine fallback)
                if query_vector:
                    if self._has_pgvector_column:
                        engine = "PGVECTOR_HYBRID"
                        vec_lit = "[" + ",".join(f"{x:.6f}" for x in query_vector) + "]"
                        params: list[Any] = [vec_lit, account_id, perm_list, account_id, perm_list]
                        if kb_filter:
                            params.append(kb_filter)
                        params.extend([len(query_vector), vec_lit, limit])
                        await cur.execute(
                            f"""
                            SELECT c.id, kb.id, kb.name, d.id, d.title, c.chunk_index,
                                   c.section_title, c.content,
                                   1.0 - (c.embedding_vec <=> %s::vector) AS score
                            FROM ai_kb_chunk c
                            JOIN ai_kb_document d ON d.id = c.document_id
                            JOIN ai_knowledge_base kb ON kb.id = c.knowledge_base_id
                            WHERE {auth_where} {kb_clause}
                              AND c.embedding_vec IS NOT NULL
                              AND c.embedding_dim = %s
                            ORDER BY c.embedding_vec <=> %s::vector ASC
                            LIMIT %s
                            """,
                            params,
                        )
                        for row in await cur.fetchall():
                            vector_hits.append(
                                CandidateChunk(
                                    chunk_id=row[0],
                                    kb_id=row[1],
                                    kb_name=row[2],
                                    document_id=row[3],
                                    document_title=row[4],
                                    chunk_index=row[5],
                                    section_title=row[6],
                                    content=row[7],
                                    score=max(0.0, float(row[8] or 0.0)),
                                )
                            )
                    else:
                        engine = "JSONB_COSINE_HYBRID"
                        params = [account_id, perm_list, account_id, perm_list]
                        if kb_filter:
                            params.append(kb_filter)
                        params.append(len(query_vector))
                        await cur.execute(
                            f"""
                            SELECT c.id, kb.id, kb.name, d.id, d.title, c.chunk_index,
                                   c.section_title, c.content, c.embedding_json::text
                            FROM ai_kb_chunk c
                            JOIN ai_kb_document d ON d.id = c.document_id
                            JOIN ai_knowledge_base kb ON kb.id = c.knowledge_base_id
                            WHERE {auth_where} {kb_clause}
                              AND c.embedding_json IS NOT NULL
                              AND c.embedding_dim = %s
                            LIMIT 500
                            """,
                            params,
                        )
                        scored: list[CandidateChunk] = []
                        for row in await cur.fetchall():
                            emb = json.loads(row[8]) if row[8] else []
                            sim = _cosine_similarity(query_vector, emb)
                            if sim > 0.05:
                                scored.append(
                                    CandidateChunk(
                                        chunk_id=row[0],
                                        kb_id=row[1],
                                        kb_name=row[2],
                                        document_id=row[3],
                                        document_title=row[4],
                                        chunk_index=row[5],
                                        section_title=row[6],
                                        content=row[7],
                                        score=sim,
                                    )
                                )
                        scored.sort(key=lambda c: c.score, reverse=True)
                        vector_hits = scored[:limit]

                # 2. Full-text + bilingual token + optional pg_trgm Chinese recall
                clean_q = query.strip()
                tokens = extract_search_tokens(clean_q, max_tokens=8)
                like_patterns = [f"%{tok}%" for tok in tokens]
                token_match_clauses = " OR ".join(
                    "(LOWER(c.content) LIKE %s OR LOWER(COALESCE(c.section_title, '')) LIKE %s)"
                    for _ in like_patterns
                )
                token_hit_score = " + ".join(
                    "CASE WHEN LOWER(c.content) LIKE %s OR LOWER(COALESCE(c.section_title, '')) LIKE %s THEN 0.35 ELSE 0.0 END"
                    for _ in like_patterns
                )
                if self._has_pg_trgm:
                    if engine == "PG_FTS":
                        engine = "PG_TRGM_FTS"
                    else:
                        engine = f"{engine}_TRGM"
                    fts_params: list[Any] = [clean_q, clean_q, clean_q]
                    for pat in like_patterns:
                        fts_params.extend([pat, pat])
                    fts_params.extend([account_id, perm_list, account_id, perm_list])
                    if kb_filter:
                        fts_params.append(kb_filter)
                    fts_params.extend([clean_q, clean_q])
                    for pat in like_patterns:
                        fts_params.extend([pat, pat])
                    fts_params.append(limit)
                    await cur.execute(
                        f"""
                        SELECT c.id, kb.id, kb.name, d.id, d.title, c.chunk_index,
                               c.section_title, c.content,
                               ts_rank(c.content_tsv, plainto_tsquery('simple', %s))
                               + GREATEST(similarity(c.content, %s), word_similarity(%s, c.content)) * 1.5
                               + ({token_hit_score}) AS fts_score
                        FROM ai_kb_chunk c
                        JOIN ai_kb_document d ON d.id = c.document_id
                        JOIN ai_knowledge_base kb ON kb.id = c.knowledge_base_id
                        WHERE {auth_where} {kb_clause}
                          AND (
                              c.content_tsv @@ plainto_tsquery('simple', %s)
                              OR word_similarity(%s, c.content) >= 0.25
                              OR {token_match_clauses}
                          )
                        ORDER BY fts_score DESC, c.id ASC
                        LIMIT %s
                        """,
                        fts_params,
                    )
                else:
                    fts_params = [clean_q]
                    for pat in like_patterns:
                        fts_params.extend([pat, pat])
                    fts_params.extend([account_id, perm_list, account_id, perm_list])
                    if kb_filter:
                        fts_params.append(kb_filter)
                    fts_params.append(clean_q)
                    for pat in like_patterns:
                        fts_params.extend([pat, pat])
                    fts_params.append(limit)
                    await cur.execute(
                        f"""
                        SELECT c.id, kb.id, kb.name, d.id, d.title, c.chunk_index,
                               c.section_title, c.content,
                               ts_rank(c.content_tsv, plainto_tsquery('simple', %s))
                               + ({token_hit_score}) AS fts_score
                        FROM ai_kb_chunk c
                        JOIN ai_kb_document d ON d.id = c.document_id
                        JOIN ai_knowledge_base kb ON kb.id = c.knowledge_base_id
                        WHERE {auth_where} {kb_clause}
                          AND (
                              c.content_tsv @@ plainto_tsquery('simple', %s)
                              OR {token_match_clauses}
                          )
                        ORDER BY fts_score DESC, c.id ASC
                        LIMIT %s
                        """,
                        fts_params,
                    )
                for row in await cur.fetchall():
                    fts_hits.append(
                        CandidateChunk(
                            chunk_id=row[0],
                            kb_id=row[1],
                            kb_name=row[2],
                            document_id=row[3],
                            document_title=row[4],
                            chunk_index=row[5],
                            section_title=row[6],
                            content=row[7],
                            score=float(row[8] or 0.0) + 0.5,
                        )
                    )

        return engine, _rrf_fuse(vector_hits, fts_hits, top_n=max(top_k * 3, 15))


@dataclass
class _MemKb:
    id: int
    name: str
    visibility_scope: str = "ALL_AI_USERS"
    required_permission: str | None = None
    created_by: int = 1
    enabled: bool = True


@dataclass
class _MemDoc:
    id: int
    kb_id: int
    title: str
    visibility_scope: str | None = None
    required_permission: str | None = None
    created_by: int = 1


@dataclass
class _MemChunk:
    chunk_id: int
    kb_id: int
    document_id: int
    chunk_index: int
    section_title: str | None
    content: str
    embedding: list[float] | None = None


class InMemoryKnowledgeStore:
    """In-memory hybrid store with identical permission pre-filtering for unit tests."""

    def __init__(self) -> None:
        self.kbs: dict[int, _MemKb] = {}
        self.docs: dict[int, _MemDoc] = {}
        self.chunks: list[_MemChunk] = []
        self._chunk_seq: int = 1

    def register_kb(
        self,
        *,
        kb_id: int,
        name: str,
        visibility_scope: str = "ALL_AI_USERS",
        required_permission: str | None = None,
        created_by: int = 1,
        enabled: bool = True,
    ) -> None:
        self.kbs[kb_id] = _MemKb(
            id=kb_id,
            name=name,
            visibility_scope=visibility_scope,
            required_permission=required_permission,
            created_by=created_by,
            enabled=enabled,
        )

    def register_document(
        self,
        *,
        doc_id: int,
        kb_id: int,
        title: str,
        visibility_scope: str | None = None,
        required_permission: str | None = None,
        created_by: int = 1,
    ) -> None:
        self.docs[doc_id] = _MemDoc(
            id=doc_id,
            kb_id=kb_id,
            title=title,
            visibility_scope=visibility_scope,
            required_permission=required_permission,
            created_by=created_by,
        )

    async def save_document_chunks(
        self,
        *,
        knowledge_base_id: int,
        document_id: int,
        chunks: list[ChunkItem],
        embeddings: list[list[float]] | None,
    ) -> int | None:
        self.chunks = [c for c in self.chunks if c.document_id != document_id]
        dim = len(embeddings[0]) if embeddings and embeddings[0] else None
        for i, item in enumerate(chunks):
            emb = embeddings[i] if embeddings and i < len(embeddings) else None
            self.chunks.append(
                _MemChunk(
                    chunk_id=self._chunk_seq,
                    kb_id=knowledge_base_id,
                    document_id=document_id,
                    chunk_index=item.chunk_index,
                    section_title=item.section_title,
                    content=item.content,
                    embedding=emb,
                )
            )
            self._chunk_seq += 1
        return dim

    async def hybrid_search(
        self,
        *,
        query: str,
        account_id: int,
        permissions: list[str],
        knowledge_base_ids: list[int],
        top_k: int,
        query_vector: list[float] | None,
    ) -> tuple[str, list[CandidateChunk]]:
        perm_set = set(permissions or [])
        kb_filter = set(knowledge_base_ids or [])
        q_lower = query.strip().lower()

        vec_hits: list[CandidateChunk] = []
        kw_hits: list[CandidateChunk] = []
        for ch in self.chunks:
            kb = self.kbs.get(ch.kb_id)
            doc = self.docs.get(ch.document_id)
            if kb is None or doc is None or not kb.enabled:
                continue
            if kb_filter and kb.id not in kb_filter:
                continue
            if not _is_visible(kb.visibility_scope, kb.required_permission, kb.created_by, account_id, perm_set):
                continue
            if doc.visibility_scope and not _is_visible(
                doc.visibility_scope, doc.required_permission, doc.created_by, account_id, perm_set
            ):
                continue

            if query_vector and ch.embedding:
                sim = _cosine_similarity(query_vector, ch.embedding)
                if sim > 0.05:
                    vec_hits.append(
                        CandidateChunk(
                            ch.chunk_id, kb.id, kb.name, doc.id, doc.title,
                            ch.chunk_index, ch.section_title, ch.content, sim
                        )
                    )
            haystack = ((ch.section_title or "") + " " + ch.content).lower()
            if q_lower and any(tok in haystack for tok in _tokenize_query(q_lower)):
                overlap = sum(1 for tok in _tokenize_query(q_lower) if tok in haystack)
                kw_hits.append(
                    CandidateChunk(
                        ch.chunk_id, kb.id, kb.name, doc.id, doc.title,
                        ch.chunk_index, ch.section_title, ch.content, float(overlap)
                    )
                )

        vec_hits.sort(key=lambda c: c.score, reverse=True)
        kw_hits.sort(key=lambda c: c.score, reverse=True)
        engine = "INMEM_HYBRID" if query_vector else "INMEM_FTS"
        return engine, _rrf_fuse(vec_hits, kw_hits, top_n=max(top_k * 3, 15))


def _tokenize_query(q_lower: str) -> list[str]:
    return extract_search_tokens(q_lower, max_tokens=10) or [q_lower]


def _rrf_fuse(
    vector_hits: list[CandidateChunk],
    fts_hits: list[CandidateChunk],
    *,
    top_n: int,
    k: int = 60,
) -> list[CandidateChunk]:
    scores: dict[int, float] = {}
    by_id: dict[int, CandidateChunk] = {}

    for rank, item in enumerate(vector_hits, start=1):
        by_id[item.chunk_id] = item
        scores[item.chunk_id] = scores.get(item.chunk_id, 0.0) + 1.0 / (k + rank)

    for rank, item in enumerate(fts_hits, start=1):
        by_id.setdefault(item.chunk_id, item)
        scores[item.chunk_id] = scores.get(item.chunk_id, 0.0) + 1.0 / (k + rank)

    ranked_ids = sorted(scores.keys(), key=lambda cid: scores[cid], reverse=True)[:top_n]
    max_score = max(scores.values()) if scores else 1.0
    fused: list[CandidateChunk] = []
    for cid in ranked_ids:
        item = by_id[cid]
        normalized = min(1.0, scores[cid] / max_score) if max_score > 0 else 0.0
        fused.append(
            CandidateChunk(
                chunk_id=item.chunk_id,
                kb_id=item.kb_id,
                kb_name=item.kb_name,
                document_id=item.document_id,
                document_title=item.document_title,
                chunk_index=item.chunk_index,
                section_title=item.section_title,
                content=item.content,
                score=round(normalized, 4),
            )
        )
    return fused


@dataclass
class RagService:
    """Orchestrates document ingestion and permission-prefiltered hybrid retrieval."""

    store: KnowledgeStore
    embedding_client: EmbeddingClient = field(default_factory=HttpEmbeddingClient)
    rerank_client: RerankClient = field(default_factory=HttpRerankClient)

    async def ingest_document(
        self,
        *,
        knowledge_base_id: int,
        document_id: int,
        file_name: str,
        mime_type: str,
        raw_text: str | None,
        file_content_base64: str | None,
        chunk_size: int,
        chunk_overlap: int,
        embedding_model: RuntimeModelConfig | None,
    ) -> dict[str, Any]:
        text = parse_document_text(
            file_name=file_name,
            mime_type=mime_type,
            raw_text=raw_text,
            file_content_base64=file_content_base64,
        )
        chunks = split_text_chunks(text, chunk_size=chunk_size, chunk_overlap=chunk_overlap)
        if not chunks:
            return {
                "documentId": document_id,
                "status": "FAILED",
                "chunkCount": 0,
                "embeddingDim": None,
                "errorMessage": "文档未能提取到有效文本内容",
            }

        embeddings: list[list[float]] | None = None
        if embedding_model is not None:
            embeddings = await self.embedding_client.embed_texts(
                [c.content for c in chunks],
                embedding_model,
            )

        dim = await self.store.save_document_chunks(
            knowledge_base_id=knowledge_base_id,
            document_id=document_id,
            chunks=chunks,
            embeddings=embeddings,
        )
        return {
            "documentId": document_id,
            "status": "READY",
            "chunkCount": len(chunks),
            "embeddingDim": dim,
            "errorMessage": None,
        }

    async def search(
        self,
        *,
        query: str,
        account_id: int,
        permissions: list[str],
        knowledge_base_ids: list[int],
        top_k: int,
        use_rerank: bool,
        embedding_model: RuntimeModelConfig | None,
        rerank_model: RuntimeModelConfig | None,
    ) -> dict[str, Any]:
        started = time.perf_counter()
        query_vector: list[float] | None = None
        if embedding_model is not None and query.strip():
            try:
                vecs = await self.embedding_client.embed_texts([query.strip()], embedding_model)
                query_vector = vecs[0] if vecs else None
            except Exception as exc:  # noqa: BLE001
                logger.warning("Query embedding failed; falling back to FTS: %s", type(exc).__name__)

        engine, candidates = await self.store.hybrid_search(
            query=query,
            account_id=account_id,
            permissions=permissions,
            knowledge_base_ids=knowledge_base_ids,
            top_k=top_k,
            query_vector=query_vector,
        )

        final_candidates = candidates[:top_k]
        if use_rerank and rerank_model is not None and len(candidates) > 1:
            ranked = await self.rerank_client.rerank(
                query=query,
                documents=[c.content for c in candidates],
                top_n=top_k,
                model_config=rerank_model,
            )
            reranked: list[CandidateChunk] = []
            for idx, score in ranked:
                c = candidates[idx]
                reranked.append(
                    CandidateChunk(
                        c.chunk_id, c.kb_id, c.kb_name, c.document_id, c.document_title,
                        c.chunk_index, c.section_title, c.content, round(score, 4)
                    )
                )
            if reranked:
                final_candidates = reranked
                engine = f"{engine}+RERANK"

        hits = [
            {
                "index": i,
                "knowledgeBaseId": c.kb_id,
                "knowledgeBaseName": c.kb_name,
                "documentId": c.document_id,
                "documentTitle": c.document_title,
                "chunkId": c.chunk_id,
                "chunkIndex": c.chunk_index,
                "sectionTitle": c.section_title,
                "snippet": c.content if len(c.content) <= 320 else c.content[:320] + "...",
                "score": c.score,
            }
            for i, c in enumerate(final_candidates, start=1)
        ]
        latency_ms = int((time.perf_counter() - started) * 1000)
        return {
            "query": query,
            "engine": engine,
            "latencyMs": latency_ms,
            "hits": hits,
        }
