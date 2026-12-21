"""Dynamic OpenAI-compatible Embedding and Rerank HTTP clients (credentials never persisted)."""

from __future__ import annotations

import logging
from typing import Protocol

import httpx

from app.schemas.chat import RuntimeModelConfig

logger = logging.getLogger(__name__)


class EmbeddingClient(Protocol):
    """Protocol for computing dense embeddings."""

    async def embed_texts(
        self,
        texts: list[str],
        model_config: RuntimeModelConfig,
    ) -> list[list[float]]: ...


class RerankClient(Protocol):
    """Protocol for reranking candidate snippets against a query."""

    async def rerank(
        self,
        query: str,
        documents: list[str],
        top_n: int,
        model_config: RuntimeModelConfig,
    ) -> list[tuple[int, float]]: ...


class HttpEmbeddingClient:
    """OpenAI / DashScope compatible /embeddings batch client."""

    def __init__(self, timeout_seconds: float = 45.0, batch_size: int = 16) -> None:
        self._timeout = timeout_seconds
        self._batch_size = max(1, batch_size)

    async def embed_texts(
        self,
        texts: list[str],
        model_config: RuntimeModelConfig,
    ) -> list[list[float]]:
        if not texts:
            return []
        endpoint = _resolve_endpoint(model_config.base_url, "/embeddings")
        headers = _build_headers(model_config.api_key)
        vectors: list[list[float]] = []

        async with httpx.AsyncClient(timeout=self._timeout) as client:
            for start in range(0, len(texts), self._batch_size):
                batch = texts[start : start + self._batch_size]
                resp = await client.post(
                    endpoint,
                    json={"model": model_config.model_name, "input": batch},
                    headers=headers,
                )
                resp.raise_for_status()
                data = resp.json().get("data") or []
                data_sorted = sorted(data, key=lambda item: int(item.get("index", 0)))
                for item in data_sorted:
                    emb = item.get("embedding")
                    if not isinstance(emb, list):
                        raise ValueError("Embedding response missing numeric vector")
                    vectors.append([float(x) for x in emb])
        return vectors


class HttpRerankClient:
    """OpenAI-like / DashScope compatible /rerank client returning (doc_index, score) pairs."""

    def __init__(self, timeout_seconds: float = 30.0) -> None:
        self._timeout = timeout_seconds

    async def rerank(
        self,
        query: str,
        documents: list[str],
        top_n: int,
        model_config: RuntimeModelConfig,
    ) -> list[tuple[int, float]]:
        if not documents:
            return []
        endpoint = _resolve_endpoint(model_config.base_url, "/rerank")
        headers = _build_headers(model_config.api_key)
        payload = {
            "model": model_config.model_name,
            "query": query,
            "documents": documents,
            "top_n": min(max(1, top_n), len(documents)),
        }
        try:
            async with httpx.AsyncClient(timeout=self._timeout) as client:
                resp = await client.post(endpoint, json=payload, headers=headers)
                resp.raise_for_status()
                body = resp.json()
            results = body.get("results") or (body.get("output") or {}).get("results") or []
            ranked: list[tuple[int, float]] = []
            for item in results:
                idx = int(item.get("index", 0))
                score = float(item.get("relevance_score", item.get("score", 0.0)))
                if 0 <= idx < len(documents):
                    ranked.append((idx, score))
            ranked.sort(key=lambda pair: pair[1], reverse=True)
            return ranked[:top_n]
        except Exception as exc:  # noqa: BLE001
            logger.warning("Rerank request failed; falling back to RRF ordering: %s", type(exc).__name__)
            return [(i, 1.0 / (i + 1)) for i in range(min(top_n, len(documents)))]


def _resolve_endpoint(base_url: str, suffix: str) -> str:
    trimmed = base_url.strip().rstrip("/")
    if trimmed.endswith(suffix):
        return trimmed
    return f"{trimmed}{suffix}"


def _build_headers(api_key: str) -> dict[str, str]:
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if api_key and api_key.strip():
        headers["Authorization"] = f"Bearer {api_key.strip()}"
    return headers
