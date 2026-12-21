"""Dynamic LLM client factory fed by per-request model routing from Java control plane."""

from __future__ import annotations

from collections.abc import Callable
from typing import Any

from langchain_core.language_models.chat_models import BaseChatModel
from langchain_openai import ChatOpenAI

from app.schemas.chat import RuntimeModelConfig

ModelBuilder = Callable[[RuntimeModelConfig, float], BaseChatModel]


def build_chat_model(model_config: RuntimeModelConfig, timeout_seconds: float) -> BaseChatModel:
    """Build a streaming-capable OpenAI-compatible chat model without persisting credentials."""
    params = dict(model_config.default_params or {})
    temperature = _extract_float(params, "temperature", default=0.3)
    max_tokens = _extract_int(params, "max_tokens")
    top_p = _extract_float(params, "top_p")

    kwargs: dict[str, Any] = {
        "model": model_config.model_name,
        "api_key": model_config.api_key or "EMPTY",
        "base_url": _normalize_openai_base_url(model_config.base_url),
        "streaming": True,
        "temperature": temperature,
        "timeout": timeout_seconds,
        "max_retries": 1,
    }
    if max_tokens is not None:
        kwargs["max_tokens"] = max_tokens
    if top_p is not None:
        kwargs["top_p"] = top_p

    return ChatOpenAI(**kwargs)


def _normalize_openai_base_url(raw_url: str) -> str:
    trimmed = raw_url.strip().rstrip("/")
    for suffix in ("/chat/completions", "/completions"):
        if trimmed.endswith(suffix):
            trimmed = trimmed[: -len(suffix)]
    return trimmed


def _extract_float(params: dict[str, Any], key: str, default: float | None = None) -> float | None:
    value = params.get(key)
    if value is None:
        return default
    try:
        return float(value)
    except (TypeError, ValueError):
        return default


def _extract_int(params: dict[str, Any], key: str) -> int | None:
    value = params.get(key)
    if value is None:
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None
