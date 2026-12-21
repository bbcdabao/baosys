"""Phase 2 top-level LangGraph main graph with permission-aware intent routing,
Tool execution, and dynamic interactive Subgraph dispatch.

Security invariant:
- Sensitive runtime values (apiKey, bearerToken, raw permissions) are passed ONLY via
  RunnableConfig["configurable"] and MUST NEVER be written into MainGraphState.
"""

from __future__ import annotations

import json
import re
import time
from typing import Annotated, Any, Literal, TypedDict

from langchain_core.messages import AIMessage, AnyMessage, HumanMessage, SystemMessage
from langchain_core.runnables import RunnableConfig
from langgraph.checkpoint.base import BaseCheckpointSaver
from langgraph.graph import END, START, StateGraph
from langgraph.graph.message import add_messages

from app.core.llm import ModelBuilder, build_chat_model
from app.dsl.compiler import DslWorkflowCompiler
from app.graphs.rag_subgraph import execute_rag_qa
from app.graphs.template_subgraph import (
    compile_template_subgraph,
    execute_readonly_template_tool,
)
from app.graphs.two_stage_router import shortlist_candidates
from app.schemas.chat import (
    RuntimeKnowledgeBaseSpec,
    RuntimeModelConfig,
    RuntimeTemplateSpec,
    RuntimeVisualWorkflowSpec,
)

MAX_HISTORY_MESSAGES = 24

NODE_LABELS: dict[str, str] = {
    "context_loader": "加载会话上下文",
    "intent_router": "意图路由分析",
    "direct_chat": "模型推理与流式回复",
    "rag_qa": "企业知识库检索与溯源回答",
    "tool_agent": "只读工具调用与汇总",
    "subgraph_dispatch": "交互式工作流子图执行",
    "visual_workflow_dispatch": "可视化工作流执行",
    "response_synthesizer": "整理回复结果",
}

RouteName = Literal[
    "direct_chat",
    "rag_qa",
    "tool_agent",
    "subgraph_dispatch",
    "visual_workflow_dispatch",
]


class MainGraphState(TypedDict, total=False):
    """Persisted top-level graph state stored by checkpointer (strictly free of credentials)."""

    messages: Annotated[list[AnyMessage], add_messages]
    source_system_code: str
    voice_reply: bool
    route: str
    matched_template_id: int | None
    matched_workflow_id: int | None
    matched_workflow_version: int | None
    matched_kb_ids: list[int]
    matched_slots: dict[str, Any]
    reply_text: str
    model_used: str
    executed: bool
    execution_success: bool | None
    execution_http_status: int | None
    extracted_data: Any
    audit_id: int | None
    step_results: list[dict[str, Any]]
    workflow_node_traces: list[dict[str, Any]]
    router_meta: dict[str, Any] | None
    citations: list[dict[str, Any]]
    workflow_view: dict[str, Any] | None
    last_node_latency_ms: int


def _extract_configurable(config: RunnableConfig) -> dict[str, Any]:
    return dict(config.get("configurable") or {})


def _build_system_prompt(
    source_system_code: str,
    voice_reply: bool,
    page_context: dict[str, Any],
) -> str:
    parts = [
        "你是 BaoSys 平台的企业级 AI 智能助手，回答应当准确、简洁、结构清晰，使用简体中文。",
        f"当前来源子系统编码：{source_system_code or 'AI'}。",
    ]
    if page_context:
        ctx_items = [f"{k}={v}" for k, v in list(page_context.items())[:8]]
        parts.append("当前页面上下文：" + "，".join(ctx_items) + "。")
    if voice_reply:
        parts.append("当前处于语音播报模式，请避免大段复杂表格和冗长代码块，输出更适合自然朗读的语句。")
    return "\n".join(parts)


def extract_text_content(content: Any) -> str:
    """Normalize LangChain message content (string or multimodal content blocks) to plain text."""
    if content is None:
        return ""
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        pieces: list[str] = []
        for item in content:
            if isinstance(item, str):
                pieces.append(item)
            elif isinstance(item, dict) and item.get("type") == "text":
                text = item.get("text")
                if isinstance(text, str):
                    pieces.append(text)
        return "".join(pieces)
    return str(content)


def _latest_user_text(state: MainGraphState) -> str:
    for msg in reversed(state.get("messages") or []):
        if isinstance(msg, HumanMessage):
            return extract_text_content(msg.content).strip()
    return ""


def _parse_router_json(raw: str) -> dict[str, Any]:
    cleaned = raw.strip()
    if cleaned.startswith("```"):
        cleaned = re.sub(r"^```[a-zA-Z0-9_-]*\s*", "", cleaned)
        cleaned = re.sub(r"\s*```$", "", cleaned)
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start < 0 or end <= start:
        return {}
    try:
        parsed = json.loads(cleaned[start : end + 1])
        return parsed if isinstance(parsed, dict) else {}
    except json.JSONDecodeError:
        return {}


async def context_loader_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Reset per-turn execution artifacts and normalize non-sensitive turn metadata."""
    started = time.perf_counter()
    cfg = _extract_configurable(config)
    source_system = str(cfg.get("source_system_code") or state.get("source_system_code") or "AI")
    voice_reply = bool(cfg.get("voice_reply", state.get("voice_reply", False)))
    elapsed_ms = int((time.perf_counter() - started) * 1000)
    return {
        "source_system_code": source_system,
        "voice_reply": voice_reply,
        "matched_template_id": None,
        "matched_workflow_id": None,
        "matched_workflow_version": None,
        "matched_kb_ids": [],
        "matched_slots": {},
        "executed": False,
        "execution_success": None,
        "execution_http_status": None,
        "extracted_data": None,
        "audit_id": None,
        "step_results": [],
        "workflow_node_traces": [],
        "router_meta": None,
        "citations": [],
        "workflow_view": None,
        "last_node_latency_ms": elapsed_ms,
    }


async def intent_router_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Classify intent across authorized Visual Workflows, Templates, Knowledge Bases, or direct_chat."""
    started = time.perf_counter()
    cfg = _extract_configurable(config)
    workflows: list[RuntimeVisualWorkflowSpec] = cfg.get("available_workflows") or []
    templates: list[RuntimeTemplateSpec] = cfg.get("available_templates") or []
    kbs: list[RuntimeKnowledgeBaseSpec] = cfg.get("available_knowledge_bases") or []
    user_text = _latest_user_text(state)

    if (not workflows and not templates and not kbs) or not user_text:
        return {
            "route": "direct_chat",
            "matched_template_id": None,
            "matched_workflow_id": None,
            "matched_workflow_version": None,
            "matched_kb_ids": [],
            "matched_slots": {},
            "last_node_latency_ms": int((time.perf_counter() - started) * 1000),
        }

    # Fast exact sample utterance match avoids an unnecessary router LLM round-trip.
    lowered = user_text.lower()
    for wf in workflows:
        for sample in wf.sample_utterances:
            if sample and sample.strip().lower() == lowered:
                return {
                    "route": "visual_workflow_dispatch",
                    "matched_template_id": None,
                    "matched_workflow_id": wf.id,
                    "matched_workflow_version": wf.version,
                    "matched_kb_ids": [],
                    "matched_slots": {},
                    "last_node_latency_ms": int((time.perf_counter() - started) * 1000),
                }
    for tpl in templates:
        for sample in tpl.sample_utterances:
            if sample and sample.strip().lower() == lowered:
                route = "tool_agent" if tpl.exposure_mode == "TOOL" else "subgraph_dispatch"
                return {
                    "route": route,
                    "matched_template_id": tpl.id,
                    "matched_workflow_id": None,
                    "matched_workflow_version": None,
                    "matched_kb_ids": [],
                    "matched_slots": {},
                    "last_node_latency_ms": int((time.perf_counter() - started) * 1000),
                }

    # Stage 1 pre-filter for 100+ workflows/templates so Stage 2 LLM stays fast & accurate.
    shortlist_threshold = int(cfg.get("router_shortlist_threshold") or 12)
    shortlist_top_k = int(cfg.get("router_shortlist_top_k") or 8)
    candidate_workflows, candidate_templates, router_meta = shortlist_candidates(
        user_text=user_text,
        source_system_code=str(state.get("source_system_code") or "AI"),
        workflows=workflows,
        templates=templates,
        threshold=shortlist_threshold,
        top_k=shortlist_top_k,
    )

    # Ask lightweight (fast or primary) LLM to classify intent strictly within shortlisted catalogs.
    visual_catalog = [
        {
            "workflowCode": wf.workflow_code,
            "name": wf.name,
            "targetSystem": wf.target_system_code,
            "exposureMode": wf.exposure_mode,
            "description": wf.description,
            "samples": wf.sample_utterances[:5],
        }
        for wf in candidate_workflows
    ]
    catalog = [
        {
            "templateCode": tpl.template_code,
            "name": tpl.name,
            "targetSystem": tpl.target_system_code,
            "exposureMode": tpl.exposure_mode,
            "intent": tpl.intent_description,
            "samples": tpl.sample_utterances[:5],
            "slots": [
                {"slotKey": s.slot_key, "label": s.label, "sensitive": s.sensitive}
                for s in tpl.slots
                if not s.sensitive
            ],
        }
        for tpl in candidate_templates
    ]
    kb_catalog = [
        {"id": kb.id, "kbCode": kb.kb_code, "name": kb.name, "description": kb.description}
        for kb in kbs
    ]

    router_model_cfg: RuntimeModelConfig = cfg.get("fast_model") or cfg["primary_model"]
    timeout = float(cfg.get("llm_timeout_seconds", 90.0))
    builder: ModelBuilder = cfg.get("model_builder", build_chat_model)

    system_prompt = (
        "你是 BaoSys AI 智能中台的意图路由网关。请根据用户问题从授权可视化工作流、接口模板工作流或企业知识库目录中判断最佳路由：\n"
        "- 若命中可视化编排工作流：返回 intent='VISUAL_WORKFLOW' 与 matchedWorkflowCode；\n"
        "- 若命中接口模板工作流：返回 intent='WORKFLOW' 与 matchedTemplateCode；\n"
        "- 若用户在询问企业制度、安全规范、操作手册、FAQ 或文档资料且存在相关知识库：返回 intent='RAG' 与 matchedKbIds（空数组表示检索全部有权知识库）；\n"
        "- 若仅为普通闲聊或通用知识问答：返回 intent='CHAT'。\n"
        '严格返回单个 JSON 对象：{"intent": "VISUAL_WORKFLOW"|"WORKFLOW"|"RAG"|"CHAT", "matchedWorkflowCode": string|null, "matchedTemplateCode": string|null, "matchedKbIds": [int], "extractedSlots": {...}}\n'
        "严禁编造不在目录中的 workflowCode 或 templateCode，严禁提取敏感密码。"
    )
    user_prompt = (
        f"当前来源系统：{state.get('source_system_code', 'AI')}\n"
        f"授权可视化工作流目录：\n{json.dumps(visual_catalog, ensure_ascii=False)}\n"
        f"授权接口模板工作流目录：\n{json.dumps(catalog, ensure_ascii=False)}\n"
        f"授权企业知识库目录：\n{json.dumps(kb_catalog, ensure_ascii=False)}\n"
        f"用户输入：{user_text}"
    )

    matched_wf: RuntimeVisualWorkflowSpec | None = None
    matched_tpl: RuntimeTemplateSpec | None = None
    matched_kb_ids: list[int] = []
    use_rag = False
    extracted_slots: dict[str, Any] = {}
    allowed_kb_id_set = {kb.id for kb in kbs}
    try:
        model = builder(router_model_cfg, timeout)
        ai_msg = await model.ainvoke(
            [SystemMessage(content=system_prompt), HumanMessage(content=user_prompt)]
        )
        parsed = _parse_router_json(extract_text_content(ai_msg.content))
        intent = str(parsed.get("intent") or "").upper()
        wf_code = parsed.get("matchedWorkflowCode")
        if isinstance(wf_code, str) and wf_code.strip():
            wf_clean = wf_code.strip()
            for wf in workflows:
                if wf.workflow_code == wf_clean:
                    matched_wf = wf
                    break
        if matched_wf is None:
            code = parsed.get("matchedTemplateCode")
            if isinstance(code, str) and code.strip():
                code_clean = code.strip()
                for tpl in templates:
                    if tpl.template_code == code_clean:
                        matched_tpl = tpl
                        break
        if isinstance(parsed.get("extractedSlots"), dict):
            extracted_slots = parsed["extractedSlots"]
        if matched_wf is None and matched_tpl is None and intent == "RAG" and kbs:
            use_rag = True
            raw_ids = parsed.get("matchedKbIds")
            if isinstance(raw_ids, list):
                matched_kb_ids = [
                    int(x) for x in raw_ids if isinstance(x, int) and x in allowed_kb_id_set
                ]
    except Exception:  # noqa: BLE001
        matched_wf = None
        matched_tpl = None

    elapsed_ms = int((time.perf_counter() - started) * 1000)
    if matched_wf is not None:
        return {
            "route": "visual_workflow_dispatch",
            "matched_template_id": None,
            "matched_workflow_id": matched_wf.id,
            "matched_workflow_version": matched_wf.version,
            "matched_kb_ids": [],
            "matched_slots": extracted_slots,
            "router_meta": router_meta,
            "last_node_latency_ms": elapsed_ms,
        }

    if matched_tpl is not None:
        route: RouteName = "tool_agent" if matched_tpl.exposure_mode == "TOOL" else "subgraph_dispatch"
        return {
            "route": route,
            "matched_template_id": matched_tpl.id,
            "matched_workflow_id": None,
            "matched_workflow_version": None,
            "matched_kb_ids": [],
            "matched_slots": extracted_slots,
            "router_meta": router_meta,
            "last_node_latency_ms": elapsed_ms,
        }

    if use_rag:
        return {
            "route": "rag_qa",
            "matched_template_id": None,
            "matched_workflow_id": None,
            "matched_workflow_version": None,
            "matched_kb_ids": matched_kb_ids,
            "matched_slots": {},
            "router_meta": router_meta,
            "last_node_latency_ms": elapsed_ms,
        }

    return {
        "route": "direct_chat",
        "matched_template_id": None,
        "matched_workflow_id": None,
        "matched_workflow_version": None,
        "matched_kb_ids": [],
        "matched_slots": {},
        "router_meta": router_meta,
        "last_node_latency_ms": elapsed_ms,
    }


def _select_route(state: MainGraphState) -> RouteName:
    route = state.get("route") or "direct_chat"
    if route in (
        "direct_chat",
        "rag_qa",
        "tool_agent",
        "subgraph_dispatch",
        "visual_workflow_dispatch",
    ):
        return route  # type: ignore[return-value]
    return "direct_chat"


async def direct_chat_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Invoke the resolved LLM with streaming enabled so LangGraph emits live token chunks."""
    started = time.perf_counter()
    cfg = _extract_configurable(config)
    primary_model: RuntimeModelConfig = cfg["primary_model"]
    timeout_seconds = float(cfg.get("llm_timeout_seconds", 90.0))
    model_builder: ModelBuilder = cfg.get("model_builder", build_chat_model)
    page_context: dict[str, Any] = cfg.get("page_context") or {}

    chat_model = model_builder(primary_model, timeout_seconds)
    system_prompt = _build_system_prompt(
        source_system_code=state.get("source_system_code", "AI"),
        voice_reply=bool(state.get("voice_reply", False)),
        page_context=page_context,
    )
    history = list(state.get("messages") or [])[-MAX_HISTORY_MESSAGES:]
    prompt_messages: list[AnyMessage] = [SystemMessage(content=system_prompt), *history]

    ai_message = await chat_model.ainvoke(prompt_messages, config=config)
    reply_text = extract_text_content(ai_message.content)
    elapsed_ms = int((time.perf_counter() - started) * 1000)

    if not isinstance(ai_message, AIMessage):
        ai_message = AIMessage(content=reply_text)

    return {
        "messages": [ai_message],
        "reply_text": reply_text,
        "model_used": primary_model.model_name,
        "last_node_latency_ms": elapsed_ms,
    }


async def rag_qa_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Execute permission-prefiltered hybrid RAG retrieval and generate grounded streaming answer."""
    started = time.perf_counter()
    outcome = await execute_rag_qa(
        user_text=_latest_user_text(state),
        matched_kb_ids=list(state.get("matched_kb_ids") or []),
        config=config,
    )
    elapsed_ms = int((time.perf_counter() - started) * 1000)
    reply_text = str(outcome.get("reply_text") or "")
    ai_msg = outcome.get("ai_message") or AIMessage(content=reply_text)
    return {
        "messages": [ai_msg],
        "reply_text": reply_text,
        "citations": list(outcome.get("citations") or []),
        "model_used": str(outcome.get("model_used") or ""),
        "last_node_latency_ms": elapsed_ms,
    }


async def tool_agent_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Execute a stateless READ template registered in TOOL mode and stream summary."""
    started = time.perf_counter()
    cfg = _extract_configurable(config)
    templates: list[RuntimeTemplateSpec] = cfg.get("available_templates") or []
    template_id = state.get("matched_template_id")
    target = next((t for t in templates if t.id == template_id), None)
    if target is None:
        return await direct_chat_node(state, config)

    outcome = await execute_readonly_template_tool(
        template=target,
        user_text=_latest_user_text(state),
        extracted_slots=dict(state.get("matched_slots") or {}),
        config=config,
    )
    elapsed_ms = int((time.perf_counter() - started) * 1000)
    reply_text = str(outcome.get("reply_text") or "")
    return {
        "messages": [AIMessage(content=reply_text)],
        "reply_text": reply_text,
        "model_used": str(outcome.get("model_used") or cfg["primary_model"].model_name),
        "executed": bool(outcome.get("executed")),
        "execution_success": outcome.get("execution_success"),
        "execution_http_status": outcome.get("execution_http_status"),
        "extracted_data": outcome.get("extracted_data"),
        "audit_id": outcome.get("audit_id"),
        "step_results": list(outcome.get("step_results") or []),
        "workflow_view": outcome.get("workflow_view"),
        "last_node_latency_ms": elapsed_ms,
    }


def _make_subgraph_dispatch_node(template_subgraph: Any) -> Any:
    async def subgraph_dispatch_node(
        state: MainGraphState,
        config: RunnableConfig,
    ) -> dict[str, Any]:
        started = time.perf_counter()
        template_id = state.get("matched_template_id")
        if template_id is None:
            return await direct_chat_node(state, config)

        sub_input = {
            "template_id": int(template_id),
            "user_input": _latest_user_text(state),
            "collected_slots": dict(state.get("matched_slots") or {}),
            "sensitive_tickets": {},
            "lookup_candidates": [],
            "confirmed": False,
            "cancelled": False,
        }
        # Native LangGraph subgraph call: interrupts inside template_subgraph bubble up automatically
        # and resume cleanly when parent graph receives Command(resume=...).
        sub_result = await template_subgraph.ainvoke(sub_input, config=config)
        elapsed_ms = int((time.perf_counter() - started) * 1000)
        reply_text = str(sub_result.get("reply_text") or "")
        return {
            "messages": [AIMessage(content=reply_text)] if reply_text else [],
            "reply_text": reply_text,
            "model_used": str(sub_result.get("model_used") or ""),
            "executed": bool(sub_result.get("executed")),
            "execution_success": sub_result.get("execution_success"),
            "execution_http_status": sub_result.get("execution_http_status"),
            "extracted_data": sub_result.get("extracted_data"),
            "audit_id": sub_result.get("audit_id"),
            "step_results": list(sub_result.get("step_results") or []),
            "workflow_view": sub_result.get("workflow_view"),
            "last_node_latency_ms": elapsed_ms,
        }

    return subgraph_dispatch_node


def _make_visual_workflow_dispatch_node(dsl_compiler: DslWorkflowCompiler) -> Any:
    async def visual_workflow_dispatch_node(
        state: MainGraphState,
        config: RunnableConfig,
    ) -> dict[str, Any]:
        started = time.perf_counter()
        cfg = _extract_configurable(config)
        workflows: list[RuntimeVisualWorkflowSpec] = cfg.get("available_workflows") or []
        workflow_id = state.get("matched_workflow_id")
        workflow_version = state.get("matched_workflow_version")
        if workflow_id is None:
            return await direct_chat_node(state, config)

        target = next(
            (w for w in workflows if w.id == workflow_id and w.version == workflow_version),
            None,
        ) or next((w for w in workflows if w.id == workflow_id), None)
        if target is None:
            return await direct_chat_node(state, config)

        compiled = dsl_compiler.compile_cached(
            workflow_id=target.id,
            version=target.version,
            dsl=target.dsl,
        )
        sub_input = {
            "workflow_id": target.id,
            "workflow_code": target.workflow_code,
            "workflow_version": target.version,
            "user_query": _latest_user_text(state),
            "inputs": dict(state.get("matched_slots") or {}),
            "node_outputs": {},
            "node_traces": [],
            "citations": [],
        }
        sub_result = await compiled.ainvoke(sub_input, config=config)
        elapsed_ms = int((time.perf_counter() - started) * 1000)
        reply_text = str(sub_result.get("reply_text") or "")
        return {
            "messages": [AIMessage(content=reply_text)] if reply_text else [],
            "reply_text": reply_text,
            "model_used": str(
                sub_result.get("model_used") or cfg["primary_model"].model_name
            ),
            "executed": bool(sub_result.get("executed")),
            "execution_success": sub_result.get("execution_success"),
            "execution_http_status": sub_result.get("execution_http_status"),
            "extracted_data": sub_result.get("extracted_data"),
            "audit_id": sub_result.get("audit_id"),
            "workflow_node_traces": list(sub_result.get("node_traces") or []),
            "citations": list(sub_result.get("citations") or []),
            "workflow_view": {
                "status": "COMPLETED",
                "templateId": None,
                "templateCode": target.workflow_code,
                "templateName": target.name,
                "activeSlotKey": None,
                "awaitingSensitive": False,
                "collectedSlots": [],
                "missingSlots": [],
                "pendingWidget": None,
            },
            "last_node_latency_ms": elapsed_ms,
        }

    return visual_workflow_dispatch_node


async def response_synthesizer_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Finalize turn output metadata."""
    started = time.perf_counter()
    _ = config
    reply_text = (state.get("reply_text") or "").strip()
    elapsed_ms = int((time.perf_counter() - started) * 1000)
    return {
        "reply_text": reply_text,
        "last_node_latency_ms": elapsed_ms,
    }


def compile_main_graph(
    checkpointer: BaseCheckpointSaver,
    dsl_compiler: DslWorkflowCompiler | None = None,
) -> Any:
    """Build and compile the Phase 4 top-level LangGraph StateGraph."""
    template_subgraph = compile_template_subgraph()
    compiler = dsl_compiler or DslWorkflowCompiler()

    builder = StateGraph(MainGraphState)
    builder.add_node("context_loader", context_loader_node)
    builder.add_node("intent_router", intent_router_node)
    builder.add_node("direct_chat", direct_chat_node)
    builder.add_node("rag_qa", rag_qa_node)
    builder.add_node("tool_agent", tool_agent_node)
    builder.add_node("subgraph_dispatch", _make_subgraph_dispatch_node(template_subgraph))
    builder.add_node(
        "visual_workflow_dispatch",
        _make_visual_workflow_dispatch_node(compiler),
    )
    builder.add_node("response_synthesizer", response_synthesizer_node)

    builder.add_edge(START, "context_loader")
    builder.add_edge("context_loader", "intent_router")
    builder.add_conditional_edges(
        "intent_router",
        _select_route,
        {
            "direct_chat": "direct_chat",
            "rag_qa": "rag_qa",
            "tool_agent": "tool_agent",
            "subgraph_dispatch": "subgraph_dispatch",
            "visual_workflow_dispatch": "visual_workflow_dispatch",
        },
    )
    builder.add_edge("direct_chat", "response_synthesizer")
    builder.add_edge("rag_qa", "response_synthesizer")
    builder.add_edge("tool_agent", "response_synthesizer")
    builder.add_edge("subgraph_dispatch", "response_synthesizer")
    builder.add_edge("visual_workflow_dispatch", "response_synthesizer")
    builder.add_edge("response_synthesizer", END)

    return builder.compile(checkpointer=checkpointer)
