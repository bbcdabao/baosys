"""Phase 3 tests covering RAG ingestion, permission pre-filtering, hybrid+rerank retrieval, and SSE citations."""

from __future__ import annotations

import json
from typing import Any

import pytest
from httpx import ASGITransport, AsyncClient
from langchain_core.callbacks import AsyncCallbackManagerForLLMRun, CallbackManagerForLLMRun
from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import AIMessage, AIMessageChunk, BaseMessage
from langchain_core.outputs import ChatGeneration, ChatGenerationChunk, ChatResult

from app.core.config import RuntimeSettings
from app.main import create_app
from app.rag.store import InMemoryKnowledgeStore, RagService
from app.schemas.chat import RuntimeModelConfig


class FakeEmbeddingClient:
    """Deterministic toy embedding mapping keywords into 3D vectors."""

    async def embed_texts(
        self,
        texts: list[str],
        model_config: RuntimeModelConfig,
    ) -> list[list[float]]:
        _ = model_config
        vectors: list[list[float]] = []
        for t in texts:
            v0 = 1.0 if ("外包" in t or "有效期" in t) else 0.1
            v1 = 1.0 if ("报销" in t or "差旅" in t) else 0.1
            v2 = 0.5
            vectors.append([v0, v1, v2])
        return vectors


class FakeRerankClient:
    """Deterministic reranker boosting snippets that explicitly mention '30 天'."""

    async def rerank(
        self,
        query: str,
        documents: list[str],
        top_n: int,
        model_config: RuntimeModelConfig,
    ) -> list[tuple[int, float]]:
        _ = query, model_config
        scored = [
            (idx, 0.98 if "30 天" in doc else 0.42)
            for idx, doc in enumerate(documents)
        ]
        scored.sort(key=lambda item: item[1], reverse=True)
        return scored[:top_n]


class ScriptedRagLlm(BaseChatModel):
    """Scripted streaming LLM supporting both router JSON and grounded RAG reply."""

    replies: list[str]

    @property
    def _llm_type(self) -> str:
        return "scripted-rag"

    def _generate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: CallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        _ = messages, stop, run_manager, kwargs
        text = self.replies.pop(0) if self.replies else ""
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])

    async def _agenerate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: AsyncCallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        text = self.replies.pop(0) if self.replies else ""
        if run_manager is not None:
            chunk = ChatGenerationChunk(message=AIMessageChunk(content=text))
            await run_manager.on_llm_new_token(text, chunk=chunk)
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])


def _model_dict(model_name: str = "qwen-plus") -> dict[str, Any]:
    return {
        "id": 1,
        "providerCode": "qwen",
        "protocol": "OPENAI_COMPATIBLE",
        "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
        "modelName": model_name,
        "apiKey": "sk-test-rag-secret",
    }


def _parse_sse(raw: str) -> list[tuple[str, Any]]:
    events: list[tuple[str, Any]] = []
    name = ""
    data_lines: list[str] = []
    for line in raw.splitlines():
        if line.startswith("event:"):
            name = line.split(":", 1)[1].strip()
        elif line.startswith("data:"):
            data_lines.append(line.split(":", 1)[1].strip())
        elif line == "" and name:
            events.append((name, json.loads("\n".join(data_lines))))
            name = ""
            data_lines = []
    return events


@pytest.mark.asyncio
async def test_rag_ingest_permission_isolation_and_streaming_citations() -> None:
    store = InMemoryKnowledgeStore()
    store.register_kb(
        kb_id=101,
        name="IT 安全制度库",
        visibility_scope="PERMISSION_REQUIRED",
        required_permission="MGR:user:list",
        created_by=101,
    )
    store.register_document(doc_id=501, kb_id=101, title="外包账号安全管理规范")
    rag_service = RagService(
        store=store,
        embedding_client=FakeEmbeddingClient(),
        rerank_client=FakeRerankClient(),
    )

    replies = [
        json.dumps({"intent": "RAG", "matchedTemplateCode": None, "matchedKbIds": [101]}),
        "根据《外包账号安全管理规范》[1]，外包测试账号有效期默认 30 天。",
    ]
    app = create_app(
        settings=RuntimeSettings(internal_token="rag-tok", checkpointer_backend="memory"),
        model_builder=lambda cfg, timeout: ScriptedRagLlm(replies=replies),
        rag_service=rag_service,
    )
    headers = {"X-Internal-Token": "rag-tok"}

    async with app.router.lifespan_context(app):
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            # 1. Ingest markdown policy document with embedding model
            ingest_resp = await client.post(
                "/runtime/v1/kb/ingest",
                headers=headers,
                json={
                    "knowledgeBaseId": 101,
                    "documentId": 501,
                    "title": "外包账号安全管理规范",
                    "fileName": "policy.md",
                    "mimeType": "text/markdown",
                    "rawText": "# 有效期规则\n外包人员账号有效期默认 30 天，须设置强密码。\n\n# 审批说明\n由直属主管确认。",
                    "chunkSize": 200,
                    "chunkOverlap": 20,
                    "embeddingModel": _model_dict("text-embedding-v3"),
                },
            )
            assert ingest_resp.status_code == 200
            assert ingest_resp.json()["status"] == "READY"
            assert ingest_resp.json()["embeddingDim"] == 3

            # 2. Unauthorized user gets 0 hits (strict pre-filtering)
            denied_search = await client.post(
                "/runtime/v1/kb/search",
                headers=headers,
                json={
                    "query": "外包账号有效期多久",
                    "accountId": 202,
                    "permissions": ["AI:chat:use"],
                    "knowledgeBaseIds": [101],
                    "topK": 5,
                    "useRerank": True,
                    "embeddingModel": _model_dict("text-embedding-v3"),
                    "rerankModel": _model_dict("gte-rerank-v2"),
                },
            )
            assert denied_search.status_code == 200
            assert denied_search.json()["hits"] == []

            # 3. Authorized user gets reranked hit
            ok_search = await client.post(
                "/runtime/v1/kb/search",
                headers=headers,
                json={
                    "query": "外包账号有效期多久",
                    "accountId": 101,
                    "permissions": ["AI:chat:use", "MGR:user:list"],
                    "knowledgeBaseIds": [101],
                    "topK": 5,
                    "useRerank": True,
                    "embeddingModel": _model_dict("text-embedding-v3"),
                    "rerankModel": _model_dict("gte-rerank-v2"),
                },
            )
            assert ok_search.status_code == 200
            search_data = ok_search.json()
            assert "RERANK" in search_data["engine"]
            assert len(search_data["hits"]) >= 1
            assert "30 天" in search_data["hits"][0]["snippet"]

            # 4. Main graph SSE routes to rag_qa and emits citation + delta + done
            stream_resp = await client.post(
                "/runtime/v1/chat/stream",
                headers=headers,
                json={
                    "sessionUuid": "sess-rag-1",
                    "threadId": "sess-rag-1",
                    "accountId": 101,
                    "sourceSystemCode": "AI",
                    "message": "外包人员账号有效期多久？",
                    "permissions": ["AI:chat:use", "MGR:user:list"],
                    "primaryModel": _model_dict("qwen-plus"),
                    "embeddingModel": _model_dict("text-embedding-v3"),
                    "rerankModel": _model_dict("gte-rerank-v2"),
                    "availableKnowledgeBases": [
                        {
                            "id": 101,
                            "kbCode": "it_sec",
                            "name": "IT 安全制度库",
                            "description": "账号安全管理与外包有效期规范",
                        }
                    ],
                },
            )
            assert stream_resp.status_code == 200
            events = _parse_sse(stream_resp.text)
            event_names = [n for n, _ in events]
            assert "citation" in event_names
            assert event_names[-1] == "done"
            done_payload = events[-1][1]
            assert done_payload["route"] == "rag_qa"
            assert "30 天" in done_payload["replyText"]
            assert len(done_payload["citations"]) >= 1
