"""Runtime configuration loaded from environment variables."""

from __future__ import annotations

import re
from functools import lru_cache
from typing import Literal

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

_SCHEMA_NAME_RE = re.compile(r"^[a-zA-Z_][a-zA-Z0-9_]{0,62}$")


class RuntimeSettings(BaseSettings):
    """Settings for the LangGraph execution runtime."""

    model_config = SettingsConfigDict(
        env_prefix="AI_RUNTIME_",
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    host: str = "0.0.0.0"
    port: int = 9093
    log_level: str = "INFO"

    internal_token: str = ""
    allow_insecure_dev: bool = False

    checkpointer_backend: Literal["postgres", "memory"] = "postgres"
    database_url: str = ""
    checkpoint_schema: str = "ai_runtime"
    db_pool_min_size: int = Field(default=1, ge=1, le=20)
    db_pool_max_size: int = Field(default=10, ge=1, le=100)

    java_callback_url: str = "http://127.0.0.1:9092/baosys-ai"
    default_recursion_limit: int = Field(default=25, ge=5, le=100)
    max_workflow_steps: int = Field(default=30, ge=5, le=120)
    workflow_timeout_seconds: float = Field(default=90.0, ge=5.0, le=300.0)
    node_timeout_seconds: float = Field(default=45.0, ge=3.0, le=180.0)
    llm_timeout_seconds: float = Field(default=90.0, ge=5.0, le=300.0)
    router_shortlist_threshold: int = Field(default=12, ge=3, le=200)
    router_shortlist_top_k: int = Field(default=8, ge=2, le=30)

    @field_validator("checkpoint_schema")
    @classmethod
    def validate_schema_name(cls, value: str) -> str:
        cleaned = value.strip()
        if not _SCHEMA_NAME_RE.match(cleaned):
            raise ValueError(f"Invalid PostgreSQL schema identifier: {value!r}")
        return cleaned


@lru_cache
def get_settings() -> RuntimeSettings:
    """Return cached runtime settings."""
    return RuntimeSettings()
