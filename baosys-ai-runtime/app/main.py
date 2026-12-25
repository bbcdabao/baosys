"""FastAPI application entry point for BaoSys AI Runtime."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api.routes import router
from app.clients.java_executor import HttpJavaExecutorClient, JavaExecutorClient
from app.core.config import RuntimeSettings, get_settings
from app.core.llm import ModelBuilder, build_chat_model
from app.dsl.compiler import DslWorkflowCompiler
from app.graphs.checkpointer import CheckpointerManager
from app.graphs.main_graph import compile_main_graph
from app.rag.store import InMemoryKnowledgeStore, PostgresKnowledgeStore, RagService


def create_app(
    settings: RuntimeSettings | None = None,
    model_builder: ModelBuilder = build_chat_model,
    java_executor: JavaExecutorClient | None = None,
    rag_service: RagService | None = None,
) -> FastAPI:
    """Construct the FastAPI app with configurable settings, model builder, executor, and RAG."""
    resolved_settings = settings or get_settings()
    resolved_executor: JavaExecutorClient = java_executor or HttpJavaExecutorClient(
        base_url=resolved_settings.java_callback_url,
        internal_token=resolved_settings.internal_token,
    )

    logging.basicConfig(
        level=getattr(logging, resolved_settings.log_level.upper(), logging.INFO),
        format="%(asctime)s %(levelname)s [%(name)s] %(message)s",
    )

    @asynccontextmanager
    async def lifespan(application: FastAPI) -> AsyncIterator[None]:
        manager = CheckpointerManager(resolved_settings)
        saver = await manager.start()

        pg_kb_store: PostgresKnowledgeStore | None = None
        if rag_service is not None:
            active_rag = rag_service
        elif (
            resolved_settings.checkpointer_backend == "postgres"
            and resolved_settings.database_url.strip()
        ):
            pg_kb_store = PostgresKnowledgeStore(resolved_settings.database_url, ai_schema="ai")
            await pg_kb_store.start()
            active_rag = RagService(store=pg_kb_store)
        else:
            active_rag = RagService(store=InMemoryKnowledgeStore())

        dsl_compiler = DslWorkflowCompiler()
        application.state.settings = resolved_settings
        application.state.model_builder = model_builder
        application.state.java_executor = resolved_executor
        application.state.rag_service = active_rag
        application.state.dsl_compiler = dsl_compiler
        application.state.checkpointer_manager = manager
        application.state.main_graph = compile_main_graph(saver, dsl_compiler=dsl_compiler)
        try:
            yield
        finally:
            if hasattr(resolved_executor, "aclose"):
                await resolved_executor.aclose()
            if pg_kb_store is not None:
                await pg_kb_store.stop()
            await manager.stop()

    app = FastAPI(
        title="BaoSys AI Runtime",
        version="0.4.0",
        docs_url=None,
        redoc_url=None,
        lifespan=lifespan,
    )
    app.include_router(router)
    return app


app = create_app()
