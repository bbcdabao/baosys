"""Checkpointer lifecycle management backed by PostgreSQL (ai_runtime schema) or MemorySaver."""

from __future__ import annotations

import logging
from typing import Any

from langgraph.checkpoint.base import BaseCheckpointSaver
from langgraph.checkpoint.memory import MemorySaver

from app.core.config import RuntimeSettings

logger = logging.getLogger(__name__)


class CheckpointerManager:
    """Manages startup, schema setup, thread cleanup, and graceful shutdown of checkpointer."""

    def __init__(self, settings: RuntimeSettings) -> None:
        self._settings = settings
        self._pool: Any = None
        self._saver: BaseCheckpointSaver | None = None
        self._active_backend: str = "memory"

    @property
    def saver(self) -> BaseCheckpointSaver:
        if self._saver is None:
            raise RuntimeError("CheckpointerManager has not been started")
        return self._saver

    @property
    def active_backend(self) -> str:
        return self._active_backend

    async def start(self) -> BaseCheckpointSaver:
        """Initialize PostgreSQL checkpointer when configured, otherwise fall back to memory."""
        if (
            self._settings.checkpointer_backend == "postgres"
            and self._settings.database_url.strip()
        ):
            from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver
            from psycopg import sql
            from psycopg_pool import AsyncConnectionPool

            schema = self._settings.checkpoint_schema
            self._pool = AsyncConnectionPool(
                conninfo=self._settings.database_url,
                min_size=self._settings.db_pool_min_size,
                max_size=self._settings.db_pool_max_size,
                open=False,
                kwargs={
                    "autocommit": True,
                    "prepare_threshold": 0,
                    "options": f"-c search_path={schema},public",
                },
            )
            await self._pool.open()
            async with self._pool.connection() as conn:
                await conn.execute(
                    sql.SQL("CREATE SCHEMA IF NOT EXISTS {}").format(sql.Identifier(schema))
                )
            saver = AsyncPostgresSaver(self._pool)
            await saver.setup()
            self._saver = saver
            self._active_backend = "postgres"
            logger.info("Initialized AsyncPostgresSaver in schema=%s", schema)
            return saver

        self._saver = MemorySaver()
        self._active_backend = "memory"
        logger.info("Initialized in-memory MemorySaver checkpointer")
        return self._saver

    async def delete_thread(self, thread_id: str) -> None:
        """Delete persisted checkpoints for a conversation thread."""
        if self._saver is None:
            return
        if hasattr(self._saver, "adelete_thread"):
            await self._saver.adelete_thread(thread_id)
            return
        if self._pool is not None:
            async with self._pool.connection() as conn:
                for table in ("checkpoint_writes", "checkpoint_blobs", "checkpoints"):
                    await conn.execute(
                        f"DELETE FROM {table} WHERE thread_id = %s",
                        (thread_id,),
                    )
        elif hasattr(self._saver, "storage"):
            storage = getattr(self._saver, "storage", None)
            if isinstance(storage, dict):
                storage.pop(thread_id, None)

    async def stop(self) -> None:
        """Close PostgreSQL connection pool gracefully."""
        if self._pool is not None:
            await self._pool.close()
            self._pool = None
            logger.info("Closed PostgreSQL checkpointer connection pool")
