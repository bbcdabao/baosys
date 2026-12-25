"""FastAPI routes exposing health, LangGraph SSE streaming chat, sync turn, resume, and cleanup."""

from __future__ import annotations

import asyncio
import json
import logging
import time
import uuid
from collections.abc import AsyncIterator
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from fastapi.responses import StreamingResponse
from langchain_core.messages import AIMessageChunk, HumanMessage
from langgraph.checkpoint.memory import MemorySaver
from langgraph.errors import GraphRecursionError
from langgraph.types import Command

from app.core.llm import build_chat_model
from app.core.security import verify_internal_request
from app.dsl.compiler import WorkflowGuardrailError
from app.graphs.main_graph import NODE_LABELS, extract_text_content
from app.schemas.chat import (
    RuntimeChatRequest,
    RuntimeChatTurnResponse,
    RuntimeHealthResponse,
    RuntimeKbIngestRequest,
    RuntimeKbIngestResponse,
    RuntimeKbSearchRequest,
    RuntimeKbSearchResponse,
    RuntimeKnowledgeCitation,
    RuntimeNodeTrace,
    RuntimeResumeRequest,
    RuntimeWorkflowDryRunNodeTrace,
    RuntimeWorkflowDryRunRequest,
    RuntimeWorkflowDryRunResponse,
)

logger = logging.getLogger(__name__)
router = APIRouter()

_STREAMING_NODES = {"direct_chat", "rag_qa"}
_STREAM_OUTPUT_TAG = "baosys_stream_output"
_DRY_RUN_TTL_SECONDS = 900.0
_DRY_RUN_MAX_SESSIONS = 64


class _DryRunSessionStore:
    """Ephemeral in-memory store for interactive dry-run interrupt/resume sessions."""

    def __init__(
        self,
        ttl_seconds: float = _DRY_RUN_TTL_SECONDS,
        max_sessions: int = _DRY_RUN_MAX_SESSIONS,
    ) -> None:
        self._ttl = ttl_seconds
        self._max = max_sessions
        self._entries: dict[str, tuple[Any, MemorySaver, float]] = {}

    def _evict_expired(self) -> None:
        now = time.monotonic()
        expired = [k for k, (_, _, exp) in self._entries.items() if exp <= now]
        for k in expired:
            self._entries.pop(k, None)

    def put(self, dry_run_id: str, compiled: Any, saver: MemorySaver) -> None:
        self._evict_expired()
        if len(self._entries) >= self._max and dry_run_id not in self._entries:
            oldest_key = min(self._entries.items(), key=lambda item: item[1][2])[0]
            self._entries.pop(oldest_key, None)
        self._entries[dry_run_id] = (compiled, saver, time.monotonic() + self._ttl)

    def get(self, dry_run_id: str) -> tuple[Any, MemorySaver] | None:
        self._evict_expired()
        item = self._entries.get(dry_run_id)
        if item is None:
            return None
        compiled, saver, _ = item
        self._entries[dry_run_id] = (compiled, saver, time.monotonic() + self._ttl)
        return compiled, saver

    def remove(self, dry_run_id: str) -> None:
        self._entries.pop(dry_run_id, None)


def _get_dry_run_store(request: Request) -> _DryRunSessionStore:
    store = getattr(request.app.state, "dry_run_sessions", None)
    if store is None:
        store = _DryRunSessionStore()
        request.app.state.dry_run_sessions = store
    return store


def _format_sse(event_name: str, payload: Any) -> str:
    return f"event: {event_name}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n"


def _build_run_config(
    request: Request,
    *,
    session_uuid: str,
    thread_id: str,
    conversation_id: int | None,
    account_id: int,
    permissions: list[str],
    source_system_code: str,
    page_context: dict[str, Any],
    voice_reply: bool,
    bearer_token: str,
    primary_model: Any,
    fast_model: Any,
    available_knowledge_bases: list[Any] | None = None,
    available_workflows: list[Any] | None = None,
    embedding_model: Any = None,
    rerank_model: Any = None,
    trace_id: str,
) -> dict[str, Any]:
    settings = request.app.state.settings
    model_builder = getattr(request.app.state, "model_builder", build_chat_model)
    java_executor = getattr(request.app.state, "java_executor", None)
    rag_service = getattr(request.app.state, "rag_service", None)
    return {
        "recursion_limit": settings.default_recursion_limit,
        "configurable": {
            "session_uuid": session_uuid,
            "thread_id": thread_id,
            "conversation_id": conversation_id,
            "account_id": account_id,
            "permissions": permissions,
            "source_system_code": source_system_code,
            "page_context": page_context,
            "voice_reply": voice_reply,
            "bearer_token": bearer_token,
            "primary_model": primary_model,
            "fast_model": fast_model,
            "embedding_model": embedding_model,
            "rerank_model": rerank_model,
            "available_knowledge_bases": available_knowledge_bases or [],
            "available_workflows": available_workflows or [],
            "llm_timeout_seconds": settings.llm_timeout_seconds,
            "node_timeout_seconds": settings.node_timeout_seconds,
            "max_workflow_steps": settings.max_workflow_steps,
            "router_shortlist_threshold": settings.router_shortlist_threshold,
            "router_shortlist_top_k": settings.router_shortlist_top_k,
            "model_builder": model_builder,
            "java_executor": java_executor,
            "rag_service": rag_service,
            "trace_id": trace_id,
        },
    }


def _extract_interrupt_from_state(snapshot: Any) -> dict[str, Any] | None:
    if snapshot is None:
        return None
    tasks = getattr(snapshot, "tasks", None) or ()
    for task in tasks:
        interrupts = getattr(task, "interrupts", None) or ()
        if interrupts:
            value = getattr(interrupts[0], "value", None)
            if isinstance(value, dict):
                return value
            return {"replyText": str(value or "")}
    return None


async def _is_thread_interrupted(graph: Any, run_config: dict[str, Any]) -> bool:
    try:
        snapshot = await graph.aget_state(run_config)
        return _extract_interrupt_from_state(snapshot) is not None
    except Exception:  # noqa: BLE001
        return False


async def _clear_expired_interrupt(
    graph: Any,
    request: Request,
    run_config: dict[str, Any],
    thread_id: str,
) -> None:
    """Safely terminate an expired interrupted subgraph before processing a fresh turn."""
    try:
        await graph.ainvoke(Command(resume={"action": "CANCEL"}), config=run_config)
    except Exception as exc:  # noqa: BLE001
        logger.warning(
            "Graceful cancel of expired interrupt failed thread_id=%s err=%s; deleting thread",
            thread_id,
            type(exc).__name__,
        )
        await request.app.state.checkpointer_manager.delete_thread(thread_id)
        return

    if await _is_thread_interrupted(graph, run_config):
        logger.warning(
            "Thread %s still interrupted after graceful cancel; deleting thread checkpoints",
            thread_id,
        )
        await request.app.state.checkpointer_manager.delete_thread(thread_id)


def _build_turn_response(
    *,
    session_uuid: str,
    thread_id: str,
    state_values: dict[str, Any],
    interrupt_payload: dict[str, Any] | None,
    default_model: str,
    node_traces: list[RuntimeNodeTrace],
) -> RuntimeChatTurnResponse:
    if interrupt_payload is not None:
        return RuntimeChatTurnResponse(
            sessionUuid=session_uuid,
            threadId=thread_id,
            replyText=str(interrupt_payload.get("replyText") or ""),
            route=str(state_values.get("route") or "visual_workflow_dispatch"),
            llmModelUsed=str(state_values.get("model_used") or default_model),
            nodeTraces=node_traces,
            interrupted=True,
            activeTemplateId=None,
            activeWorkflowId=interrupt_payload.get("workflowId")
            or state_values.get("matched_workflow_id"),
            activeWorkflowVersion=interrupt_payload.get("workflowVersion")
            or state_values.get("matched_workflow_version"),
            workflow=interrupt_payload.get("workflow"),
            executed=False,
        )

    return RuntimeChatTurnResponse(
        sessionUuid=session_uuid,
        threadId=thread_id,
        replyText=str(state_values.get("reply_text") or ""),
        route=str(state_values.get("route") or "direct_chat"),
        llmModelUsed=str(state_values.get("model_used") or default_model),
        nodeTraces=node_traces,
        interrupted=False,
        activeTemplateId=None,
        activeWorkflowId=state_values.get("matched_workflow_id"),
        activeWorkflowVersion=state_values.get("matched_workflow_version"),
        workflow=state_values.get("workflow_view"),
        executed=bool(state_values.get("executed")),
        executionSuccess=state_values.get("execution_success"),
        executionHttpStatus=state_values.get("execution_http_status"),
        extractedData=state_values.get("extracted_data"),
        auditId=state_values.get("audit_id"),
        stepResults=list(state_values.get("step_results") or []),
        workflowNodeTraces=[
            RuntimeWorkflowDryRunNodeTrace(**t) if isinstance(t, dict) else t
            for t in (state_values.get("workflow_node_traces") or [])
        ],
        routerMeta=state_values.get("router_meta"),
        citations=[
            RuntimeKnowledgeCitation(**c) if isinstance(c, dict) else c
            for c in (state_values.get("citations") or [])
        ],
    )


@router.get("/health", response_model=RuntimeHealthResponse)
async def health(request: Request) -> RuntimeHealthResponse:
    """Return runtime health and active checkpointer backend."""
    manager = request.app.state.checkpointer_manager
    settings = request.app.state.settings
    return RuntimeHealthResponse(
        status="UP",
        version="0.5.0",
        checkpointerBackend=manager.active_backend,
        checkpointSchema=settings.checkpoint_schema,
    )


@router.post("/runtime/v1/workflows/dry-run", response_model=RuntimeWorkflowDryRunResponse)
async def dry_run_visual_workflow(
    payload: RuntimeWorkflowDryRunRequest,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> RuntimeWorkflowDryRunResponse:
    """Compile and sandbox-execute (or resume an interrupted) workflow DSL in an isolated MemorySaver."""
    started = time.perf_counter()
    compiler = request.app.state.dsl_compiler
    settings = request.app.state.settings
    model_builder = getattr(request.app.state, "model_builder", build_chat_model)
    java_executor = getattr(request.app.state, "java_executor", None)
    rag_service = getattr(request.app.state, "rag_service", None)
    dry_run_store = _get_dry_run_store(request)

    is_resuming = bool(payload.dry_run_id and payload.resume_action)
    dry_thread = (
        payload.dry_run_id.strip()
        if is_resuming and payload.dry_run_id
        else f"dryrun-{uuid.uuid4().hex}"
    )

    dsl_timeout = float((payload.dsl.get("settings") or {}).get("timeoutSeconds") or settings.workflow_timeout_seconds)
    effective_timeout = max(5.0, min(dsl_timeout, settings.workflow_timeout_seconds))
    run_config = {
        "recursion_limit": int((payload.dsl.get("settings") or {}).get("recursionLimit") or settings.default_recursion_limit),
        "configurable": {
            "session_uuid": dry_thread,
            "thread_id": dry_thread,
            "account_id": payload.account_id,
            "permissions": payload.permissions,
            "bearer_token": payload.bearer_token,
            "primary_model": payload.primary_model,
            "fast_model": payload.fast_model,
            "embedding_model": payload.embedding_model,
            "rerank_model": payload.rerank_model,
            "available_workflows": payload.available_workflows,
            "llm_timeout_seconds": settings.llm_timeout_seconds,
            "node_timeout_seconds": min(settings.node_timeout_seconds, effective_timeout),
            "max_workflow_steps": settings.max_workflow_steps,
            "model_builder": model_builder,
            "java_executor": java_executor,
            "rag_service": rag_service,
            "dry_run": True,
            "execute_http_in_dry_run": payload.execute_http,
            "trace_id": trace_id,
        },
    }

    try:
        if is_resuming:
            session = dry_run_store.get(dry_thread)
            if session is None:
                return RuntimeWorkflowDryRunResponse(
                    success=False,
                    engine="LANGGRAPH_DSL",
                    dryRunId=dry_thread,
                    interrupted=False,
                    replyText=None,
                    interruptPayload=None,
                    nodeTraces=[],
                    citations=[],
                    errorMessage="沙箱调试会话已过期或不存在，请重新发起调试。",
                    totalLatencyMs=int((time.perf_counter() - started) * 1000),
                )
            compiled, temp_saver = session
            resume_payload = {
                "action": payload.resume_action,
                "message": payload.resume_message,
                "slotKey": payload.resume_slot_key,
                "vaultTicket": payload.resume_vault_ticket,
                "values": payload.resume_values,
                "sensitiveTickets": payload.resume_sensitive_tickets,
            }
            graph_input: Any = Command(resume=resume_payload)
        else:
            temp_saver = MemorySaver()
            compiled = compiler.compile_cached(
                workflow_id=payload.workflow_id,
                version=payload.version,
                dsl=payload.dsl,
                checkpointer=temp_saver,
            )
            graph_input = {
                "workflow_id": payload.workflow_id,
                "workflow_code": payload.workflow_code,
                "workflow_version": payload.version,
                "user_query": payload.user_query,
                "inputs": payload.inputs,
                "step_count": 0,
                "cancelled": False,
                "node_outputs": {},
                "node_traces": [],
                "citations": [],
            }

        await asyncio.wait_for(
            compiled.ainvoke(graph_input, config=run_config),
            timeout=effective_timeout,
        )
        snapshot = await compiled.aget_state(run_config)
        values = dict(getattr(snapshot, "values", None) or {})
        interrupt_payload = _extract_interrupt_from_state(snapshot)
        elapsed = int((time.perf_counter() - started) * 1000)

        if interrupt_payload is not None:
            dry_run_store.put(dry_thread, compiled, temp_saver)
        else:
            dry_run_store.remove(dry_thread)

        return RuntimeWorkflowDryRunResponse(
            success=True,
            engine="LANGGRAPH_DSL",
            dryRunId=dry_thread,
            interrupted=interrupt_payload is not None,
            replyText=(
                str(interrupt_payload.get("replyText") or "")
                if interrupt_payload is not None
                else str(values.get("reply_text") or "")
            ),
            interruptPayload=interrupt_payload,
            nodeTraces=[
                RuntimeWorkflowDryRunNodeTrace(**t)
                for t in (values.get("node_traces") or [])
            ],
            citations=[
                RuntimeKnowledgeCitation(**c) if isinstance(c, dict) else c
                for c in (values.get("citations") or [])
            ],
            errorMessage=None,
            totalLatencyMs=elapsed,
        )
    except (WorkflowGuardrailError, GraphRecursionError, TimeoutError) as exc:
        dry_run_store.remove(dry_thread)
        elapsed = int((time.perf_counter() - started) * 1000)
        msg = (
            str(exc)
            if isinstance(exc, WorkflowGuardrailError)
            else f"工作流触发执行安全护栏（超时或达到最大递归步数上限）：{type(exc).__name__}"
        )
        logger.warning("Workflow dry-run guardrail tripped wf_id=%s err=%s", payload.workflow_id, msg)
        return RuntimeWorkflowDryRunResponse(
            success=False,
            engine="LANGGRAPH_DSL",
            dryRunId=dry_thread,
            interrupted=False,
            replyText=None,
            interruptPayload=None,
            nodeTraces=[],
            citations=[],
            errorMessage=msg,
            totalLatencyMs=elapsed,
        )
    except Exception as exc:  # noqa: BLE001
        dry_run_store.remove(dry_thread)
        elapsed = int((time.perf_counter() - started) * 1000)
        logger.warning("Workflow dry-run failed wf_id=%s err=%s", payload.workflow_id, exc)
        return RuntimeWorkflowDryRunResponse(
            success=False,
            engine="LANGGRAPH_DSL",
            dryRunId=dry_thread,
            interrupted=False,
            replyText=None,
            interruptPayload=None,
            nodeTraces=[],
            citations=[],
            errorMessage=f"沙箱调试执行失败：{exc}",
            totalLatencyMs=elapsed,
        )


@router.post("/runtime/v1/kb/ingest", response_model=RuntimeKbIngestResponse)
async def ingest_knowledge_document(
    payload: RuntimeKbIngestRequest,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> RuntimeKbIngestResponse:
    """Parse, chunk, embed, and persist a knowledge base document."""
    _ = trace_id
    rag_service = request.app.state.rag_service
    try:
        result = await rag_service.ingest_document(
            knowledge_base_id=payload.knowledge_base_id,
            document_id=payload.document_id,
            file_name=payload.file_name,
            mime_type=payload.mime_type,
            raw_text=payload.raw_text,
            file_content_base64=payload.file_content_base64,
            chunk_size=payload.chunk_size,
            chunk_overlap=payload.chunk_overlap,
            embedding_model=payload.embedding_model,
        )
        return RuntimeKbIngestResponse(**result)
    except Exception as exc:  # noqa: BLE001
        logger.exception("KB ingest failed doc_id=%s", payload.document_id)
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"文档摄取失败：{type(exc).__name__}",
        ) from exc


@router.post("/runtime/v1/kb/search", response_model=RuntimeKbSearchResponse)
async def search_knowledge_base(
    payload: RuntimeKbSearchRequest,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> RuntimeKbSearchResponse:
    """Run permission-prefiltered hybrid search (pgvector + FTS + optional Rerank)."""
    _ = trace_id
    rag_service = request.app.state.rag_service
    try:
        result = await rag_service.search(
            query=payload.query,
            account_id=payload.account_id,
            permissions=payload.permissions,
            knowledge_base_ids=payload.knowledge_base_ids,
            top_k=payload.top_k,
            use_rerank=payload.use_rerank,
            embedding_model=payload.embedding_model,
            rerank_model=payload.rerank_model,
        )
        return RuntimeKbSearchResponse(**result)
    except Exception as exc:  # noqa: BLE001
        logger.exception("KB search failed query=%s", payload.query[:80])
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"知识库检索失败：{type(exc).__name__}",
        ) from exc


@router.post("/runtime/v1/chat/stream")
async def stream_chat_turn(
    payload: RuntimeChatRequest,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> StreamingResponse:
    """Execute (or resume if interrupted) the LangGraph main graph and emit live SSE events."""
    graph = request.app.state.main_graph
    run_config = _build_run_config(
        request,
        session_uuid=payload.session_uuid,
        thread_id=payload.thread_id,
        conversation_id=payload.conversation_id,
        account_id=payload.account_id,
        permissions=payload.permissions,
        source_system_code=payload.source_system_code,
        page_context=payload.page_context,
        voice_reply=payload.voice_reply,
        bearer_token=payload.bearer_token,
        primary_model=payload.primary_model,
        fast_model=payload.fast_model,
        available_knowledge_bases=payload.available_knowledge_bases,
        available_workflows=payload.available_workflows,
        embedding_model=payload.embedding_model,
        rerank_model=payload.rerank_model,
        trace_id=trace_id,
    )

    is_resuming = await _is_thread_interrupted(graph, run_config)
    if is_resuming and payload.reset_interrupted:
        await _clear_expired_interrupt(graph, request, run_config, payload.thread_id)
        is_resuming = False

    graph_input: Any = (
        Command(resume={"action": "USER_REPLY", "message": payload.message})
        if is_resuming
        else {
            "messages": [HumanMessage(content=payload.message)],
            "source_system_code": payload.source_system_code,
            "voice_reply": payload.voice_reply,
        }
    )

    async def event_stream() -> AsyncIterator[str]:
        accumulated_deltas: list[str] = []
        node_traces: list[RuntimeNodeTrace] = []
        route = "visual_workflow_dispatch" if is_resuming else "direct_chat"

        yield _format_sse("status", {"stage": "thinking" if is_resuming else "routing"})

        try:
            async for stream_item in graph.astream(
                graph_input,
                config=run_config,
                stream_mode=["messages", "updates"],
                subgraphs=True,
            ):
                if len(stream_item) == 3:
                    namespace, mode, chunk = stream_item
                else:
                    namespace = ()
                    mode, chunk = stream_item

                if mode == "messages":
                    msg_chunk, metadata = chunk
                    meta = metadata or {}
                    node_name = meta.get("langgraph_node")
                    tags = meta.get("tags") or []
                    is_streamable = (
                        node_name in _STREAMING_NODES or _STREAM_OUTPUT_TAG in tags
                    )
                    if is_streamable and isinstance(msg_chunk, AIMessageChunk):
                        delta_text = extract_text_content(msg_chunk.content)
                        if delta_text:
                            accumulated_deltas.append(delta_text)
                            yield _format_sse("delta", {"text": delta_text})
                elif mode == "updates" and not namespace and isinstance(chunk, dict):
                    for node_name, update in chunk.items():
                        if node_name == "__interrupt__" or not isinstance(update, dict):
                            continue
                        if "route" in update and update["route"]:
                            route = str(update["route"])
                        trace_item = RuntimeNodeTrace(
                            nodeId=node_name,
                            label=NODE_LABELS.get(node_name, node_name),
                            state="done",
                            route=route if node_name == "intent_router" else None,
                            latencyMs=int(update.get("last_node_latency_ms") or 0),
                        )
                        node_traces.append(trace_item)
                        yield _format_sse("node_event", trace_item.model_dump(by_alias=True))

                        if node_name == "intent_router":
                            yield _format_sse(
                                "status",
                                {"stage": "retrieving_kb" if route == "rag_qa" else "thinking"},
                            )
                        if node_name == "rag_qa" and update.get("citations"):
                            yield _format_sse("citation", list(update["citations"]))

            snapshot = await graph.aget_state(run_config)
            state_values = dict(getattr(snapshot, "values", None) or {})
            interrupt_payload = _extract_interrupt_from_state(snapshot)

            if interrupt_payload is not None:
                yield _format_sse("interrupt", interrupt_payload)

            done_payload = _build_turn_response(
                session_uuid=payload.session_uuid,
                thread_id=payload.thread_id,
                state_values=state_values,
                interrupt_payload=interrupt_payload,
                default_model=payload.primary_model.model_name,
                node_traces=node_traces,
            )
            if not done_payload.reply_text and accumulated_deltas:
                done_payload.reply_text = "".join(accumulated_deltas).strip()
            if not accumulated_deltas and done_payload.reply_text:
                yield _format_sse("delta", {"text": done_payload.reply_text})

            yield _format_sse("done", done_payload.model_dump(by_alias=True))
        except (WorkflowGuardrailError, GraphRecursionError, TimeoutError) as exc:
            logger.warning(
                "LangGraph stream guardrail tripped trace_id=%s thread_id=%s err=%s",
                trace_id,
                payload.thread_id,
                exc,
            )
            yield _format_sse(
                "error",
                {
                    "code": getattr(exc, "code", "AI_RUNTIME_GUARDRAIL"),
                    "message": str(exc) or "工作流执行触发防死循环或超时保护护栏",
                    "traceId": trace_id,
                },
            )
        except Exception as exc:  # noqa: BLE001
            logger.exception(
                "LangGraph stream failed trace_id=%s thread_id=%s",
                trace_id,
                payload.thread_id,
            )
            yield _format_sse(
                "error",
                {
                    "code": "AI_RUNTIME_500",
                    "message": f"AI 执行引擎调用失败：{type(exc).__name__}",
                    "traceId": trace_id,
                },
            )

    return StreamingResponse(
        event_stream(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
            "X-Trace-Id": trace_id,
        },
    )


@router.post("/runtime/v1/chat/turn", response_model=RuntimeChatTurnResponse)
async def execute_chat_turn(
    payload: RuntimeChatRequest,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> RuntimeChatTurnResponse:
    """Synchronous execution endpoint sharing the exact same LangGraph main graph."""
    graph = request.app.state.main_graph
    run_config = _build_run_config(
        request,
        session_uuid=payload.session_uuid,
        thread_id=payload.thread_id,
        conversation_id=payload.conversation_id,
        account_id=payload.account_id,
        permissions=payload.permissions,
        source_system_code=payload.source_system_code,
        page_context=payload.page_context,
        voice_reply=payload.voice_reply,
        bearer_token=payload.bearer_token,
        primary_model=payload.primary_model,
        fast_model=payload.fast_model,
        available_knowledge_bases=payload.available_knowledge_bases,
        available_workflows=payload.available_workflows,
        embedding_model=payload.embedding_model,
        rerank_model=payload.rerank_model,
        trace_id=trace_id,
    )
    is_resuming = await _is_thread_interrupted(graph, run_config)
    if is_resuming and payload.reset_interrupted:
        await _clear_expired_interrupt(graph, request, run_config, payload.thread_id)
        is_resuming = False

    graph_input: Any = (
        Command(resume={"action": "USER_REPLY", "message": payload.message})
        if is_resuming
        else {
            "messages": [HumanMessage(content=payload.message)],
            "source_system_code": payload.source_system_code,
            "voice_reply": payload.voice_reply,
        }
    )

    try:
        timeout_sec = float(request.app.state.settings.workflow_timeout_seconds)
        await asyncio.wait_for(graph.ainvoke(graph_input, config=run_config), timeout=timeout_sec)
        snapshot = await graph.aget_state(run_config)
    except (WorkflowGuardrailError, GraphRecursionError, TimeoutError) as exc:
        logger.warning("LangGraph turn guardrail tripped trace_id=%s err=%s", trace_id, exc)
        raise HTTPException(
            status_code=status.HTTP_504_GATEWAY_TIMEOUT
            if isinstance(exc, TimeoutError)
            else status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=str(exc) or "工作流触发安全执行护栏（超时或防死循环上限）",
        ) from exc
    except Exception as exc:  # noqa: BLE001
        logger.exception("LangGraph turn failed trace_id=%s thread_id=%s", trace_id, payload.thread_id)
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"AI 执行引擎调用失败：{type(exc).__name__}",
        ) from exc

    return _build_turn_response(
        session_uuid=payload.session_uuid,
        thread_id=payload.thread_id,
        state_values=dict(getattr(snapshot, "values", None) or {}),
        interrupt_payload=_extract_interrupt_from_state(snapshot),
        default_model=payload.primary_model.model_name,
        node_traces=[],
    )


@router.post("/runtime/v1/chat/resume", response_model=RuntimeChatTurnResponse)
async def resume_chat_turn(
    payload: RuntimeResumeRequest,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> RuntimeChatTurnResponse:
    """Resume an interrupted LangGraph subgraph with widget input, vault ticket, confirm, or cancel."""
    graph = request.app.state.main_graph
    run_config = _build_run_config(
        request,
        session_uuid=payload.session_uuid,
        thread_id=payload.thread_id,
        conversation_id=payload.conversation_id,
        account_id=payload.account_id,
        permissions=payload.permissions,
        source_system_code=payload.source_system_code,
        page_context={},
        voice_reply=payload.voice_reply,
        bearer_token=payload.bearer_token,
        primary_model=payload.primary_model,
        fast_model=payload.fast_model,
        available_knowledge_bases=payload.available_knowledge_bases,
        available_workflows=payload.available_workflows,
        embedding_model=payload.embedding_model,
        rerank_model=payload.rerank_model,
        trace_id=trace_id,
    )

    if not await _is_thread_interrupted(graph, run_config):
        if payload.action == "CANCEL":
            return RuntimeChatTurnResponse(
                sessionUuid=payload.session_uuid,
                threadId=payload.thread_id,
                replyText="当前没有进行中的工作流。",
                route="direct_chat",
                llmModelUsed=payload.primary_model.model_name,
            )
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="当前会话没有挂起的工作流等待恢复",
        )

    resume_data = {
        "action": payload.action,
        "message": payload.message,
        "slotKey": payload.slot_key,
        "vaultTicket": payload.vault_ticket,
        "values": payload.values,
        "sensitiveTickets": payload.sensitive_tickets,
    }
    try:
        await graph.ainvoke(Command(resume=resume_data), config=run_config)
        snapshot = await graph.aget_state(run_config)
    except Exception as exc:  # noqa: BLE001
        logger.exception("LangGraph resume failed trace_id=%s thread_id=%s", trace_id, payload.thread_id)
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"AI 执行引擎恢复失败：{type(exc).__name__}",
        ) from exc

    return _build_turn_response(
        session_uuid=payload.session_uuid,
        thread_id=payload.thread_id,
        state_values=dict(getattr(snapshot, "values", None) or {}),
        interrupt_payload=_extract_interrupt_from_state(snapshot),
        default_model=payload.primary_model.model_name,
        node_traces=[],
    )


@router.delete("/runtime/v1/threads/{thread_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_thread(
    thread_id: str,
    request: Request,
    trace_id: str = Depends(verify_internal_request),
) -> Response:
    """Delete persisted LangGraph checkpoints for a deleted conversation."""
    _ = trace_id
    await request.app.state.checkpointer_manager.delete_thread(thread_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
