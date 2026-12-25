"""Unified 3-way top-level LangGraph main graph: direct_chat, rag_qa, and visual_workflow_dispatch.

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
from langgraph.types import interrupt

from app.core.llm import ModelBuilder, build_chat_model
from app.dsl.compiler import DslWorkflowCompiler
from app.graphs.rag_subgraph import execute_rag_qa
from app.graphs.two_stage_router import shortlist_candidates_async
from app.schemas.chat import (
    RuntimeKnowledgeBaseSpec,
    RuntimeModelConfig,
    RuntimeVisualWorkflowSpec,
)

MAX_HISTORY_MESSAGES = 24
CLARIFY_CONFIDENCE_THRESHOLD = 0.6

NODE_LABELS: dict[str, str] = {
    "context_loader": "加载会话上下文",
    "intent_router": "意图路由分析",
    "clarify_intent": "澄清用户意图",
    "direct_chat": "模型推理与流式回复",
    "rag_qa": "企业知识库检索与溯源回答",
    "visual_workflow_dispatch": "可视化工作流执行",
    "response_synthesizer": "整理回复结果",
}

RouteName = Literal[
    "direct_chat",
    "rag_qa",
    "visual_workflow_dispatch",
    "clarify_intent",
]

ClarifyNextName = Literal[
    "direct_chat",
    "rag_qa",
    "visual_workflow_dispatch",
    "response_synthesizer",
]


class MainGraphState(TypedDict, total=False):
    """Persisted top-level graph state stored by checkpointer (strictly free of credentials)."""

    messages: Annotated[list[AnyMessage], add_messages]
    source_system_code: str
    voice_reply: bool
    route: str
    matched_workflow_id: int | None
    matched_workflow_version: int | None
    matched_kb_ids: list[int]
    matched_slots: dict[str, Any]
    clarify_options: list[dict[str, Any]]
    router_fallback_notice: str | None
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


def _extract_recent_history(
    state: MainGraphState,
    *,
    max_messages: int = 6,
) -> list[tuple[str, str]]:
    """Return prior (role, text) turns excluding the current latest HumanMessage."""
    msgs = list(state.get("messages") or [])
    latest_user_idx = -1
    for i in range(len(msgs) - 1, -1, -1):
        if isinstance(msgs[i], HumanMessage):
            latest_user_idx = i
            break
    prior = msgs[:latest_user_idx] if latest_user_idx >= 0 else msgs
    history: list[tuple[str, str]] = []
    for msg in prior[-max_messages:]:
        text = extract_text_content(msg.content).strip()
        if not text:
            continue
        role = "USER" if isinstance(msg, HumanMessage) else "ASSISTANT"
        history.append((role, text[:240]))
    return history


def _format_recent_history_block(history: list[tuple[str, str]]) -> str:
    if not history:
        return ""
    lines = [
        f"- {'用户' if role == 'USER' else '助手'}：{text}"
        for role, text in history
    ]
    return "最近对话摘要（用于指代消解）：\n" + "\n".join(lines) + "\n"


def _parse_confidence(raw: Any) -> float | None:
    if isinstance(raw, (int, float)) and not isinstance(raw, bool):
        val = float(raw)
        if 0.0 <= val <= 1.0:
            return val
    return None


def _build_clarify_options(
    *,
    clarify_codes: list[str],
    matched_wf: RuntimeVisualWorkflowSpec | None,
    candidate_workflows: list[RuntimeVisualWorkflowSpec],
    all_workflows: list[RuntimeVisualWorkflowSpec],
    kbs: list[RuntimeKnowledgeBaseSpec],
) -> list[dict[str, Any]]:
    by_code = {wf.workflow_code: wf for wf in all_workflows}
    ordered: list[RuntimeVisualWorkflowSpec] = []
    seen_ids: set[int] = set()

    def _add_wf(wf: RuntimeVisualWorkflowSpec | None) -> None:
        if wf is not None and wf.id not in seen_ids:
            seen_ids.add(wf.id)
            ordered.append(wf)

    _add_wf(matched_wf)
    for code in clarify_codes:
        _add_wf(by_code.get(code))
    for wf in candidate_workflows:
        if len(ordered) >= 3:
            break
        _add_wf(wf)

    options: list[dict[str, Any]] = []
    for wf in ordered[:3]:
        desc = (wf.description or "").strip()
        label = f"{wf.name}（{desc[:28]}）" if desc else wf.name
        options.append(
            {
                "kind": "WORKFLOW",
                "workflowId": wf.id,
                "workflowVersion": wf.version,
                "workflowCode": wf.workflow_code,
                "label": label,
                "value": f"wf:{wf.workflow_code}",
            }
        )

    if kbs and len(options) < 4:
        kb_names = "、".join(kb.name for kb in kbs[:2])
        suffix = f"（{kb_names}）" if kb_names else ""
        options.append(
            {
                "kind": "RAG",
                "label": f"查询企业知识库{suffix}",
                "value": "rag:all",
            }
        )
    return options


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
        "matched_workflow_id": None,
        "matched_workflow_version": None,
        "matched_kb_ids": [],
        "matched_slots": {},
        "clarify_options": [],
        "router_fallback_notice": None,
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
    """Classify intent across authorized Visual Workflows, Knowledge Bases, Clarify, or direct_chat."""
    started = time.perf_counter()
    cfg = _extract_configurable(config)
    workflows: list[RuntimeVisualWorkflowSpec] = cfg.get("available_workflows") or []
    kbs: list[RuntimeKnowledgeBaseSpec] = cfg.get("available_knowledge_bases") or []
    user_text = _latest_user_text(state)

    if (not workflows and not kbs) or not user_text:
        return {
            "route": "direct_chat",
            "matched_workflow_id": None,
            "matched_workflow_version": None,
            "matched_kb_ids": [],
            "matched_slots": {},
            "clarify_options": [],
            "router_fallback_notice": None,
            "last_node_latency_ms": int((time.perf_counter() - started) * 1000),
        }

    # Fast exact sample utterance match avoids an unnecessary router LLM round-trip.
    lowered = user_text.lower()
    for wf in workflows:
        for sample in wf.sample_utterances:
            if sample and sample.strip().lower() == lowered:
                return {
                    "route": "visual_workflow_dispatch",
                    "matched_workflow_id": wf.id,
                    "matched_workflow_version": wf.version,
                    "matched_kb_ids": [],
                    "matched_slots": {},
                    "clarify_options": [],
                    "router_fallback_notice": None,
                    "last_node_latency_ms": int((time.perf_counter() - started) * 1000),
                }

    # Stage 1 pre-filter for 100+ workflows (lexical + optional cached embedding boost).
    shortlist_threshold = int(cfg.get("router_shortlist_threshold") or 12)
    shortlist_top_k = int(cfg.get("router_shortlist_top_k") or 8)
    rag_service = cfg.get("rag_service")
    embedding_client = getattr(rag_service, "embedding_client", None)
    candidate_workflows, router_meta = await shortlist_candidates_async(
        user_text=user_text,
        source_system_code=str(state.get("source_system_code") or "AI"),
        workflows=workflows,
        threshold=shortlist_threshold,
        top_k=shortlist_top_k,
        embedding_model=cfg.get("embedding_model"),
        embedding_client=embedding_client,
    )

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
    kb_catalog = [
        {"id": kb.id, "kbCode": kb.kb_code, "name": kb.name, "description": kb.description}
        for kb in kbs
    ]

    router_model_cfg: RuntimeModelConfig = cfg.get("fast_model") or cfg["primary_model"]
    timeout = float(cfg.get("llm_timeout_seconds", 90.0))
    builder: ModelBuilder = cfg.get("model_builder", build_chat_model)
    recent_history = _extract_recent_history(state, max_messages=6)
    history_block = _format_recent_history_block(recent_history)
    page_context: dict[str, Any] = cfg.get("page_context") or {}
    page_ctx_line = (
        f"当前页面上下文：{json.dumps(page_context, ensure_ascii=False)}\n"
        if page_context
        else ""
    )

    system_prompt = (
        "你是 BaoSys AI 智能中台的确定性意图路由网关。请结合最近对话上下文与授权目录判断最佳路由：\n"
        "- 若明确命中业务工作流：返回 intent='VISUAL_WORKFLOW'、matchedWorkflowCode 与 confidence(0~1)；\n"
        "- 若用户在询问企业制度、安全规范、操作手册、FAQ 或文档资料且存在相关知识库：返回 intent='RAG' 与 matchedKbIds（空数组表示检索全部有权知识库）；\n"
        "- 若用户意图明显含糊，在多个候选工作流或知识库之间难以确定，请勿盲猜：返回 intent='CLARIFY' 并在 clarifyCodes 给出 2~3 个最可能的工作流编码；\n"
        "- 若仅为普通闲聊或通用知识问答：返回 intent='CHAT'。\n"
        '严格返回单个 JSON 对象：{"intent": "VISUAL_WORKFLOW"|"RAG"|"CLARIFY"|"CHAT", "confidence": 0.95, '
        '"matchedWorkflowCode": string|null, "clarifyCodes": [string], "matchedKbIds": [int], "extractedSlots": {...}}\n'
        "严禁编造不在目录中的 workflowCode，严禁提取敏感密码。"
    )
    user_prompt = (
        f"当前来源系统：{state.get('source_system_code', 'AI')}\n"
        f"{page_ctx_line}"
        f"{history_block}"
        f"授权可视化工作流目录：\n{json.dumps(visual_catalog, ensure_ascii=False)}\n"
        f"授权企业知识库目录：\n{json.dumps(kb_catalog, ensure_ascii=False)}\n"
        f"当前用户输入：{user_text}"
    )

    matched_wf: RuntimeVisualWorkflowSpec | None = None
    matched_kb_ids: list[int] = []
    use_rag = False
    need_clarify = False
    clarify_codes: list[str] = []
    extracted_slots: dict[str, Any] = {}
    router_fallback_notice: str | None = None
    allowed_kb_id_set = {kb.id for kb in kbs}
    try:
        model = builder(router_model_cfg, timeout)
        ai_msg = await model.ainvoke(
            [SystemMessage(content=system_prompt), HumanMessage(content=user_prompt)]
        )
        parsed = _parse_router_json(extract_text_content(ai_msg.content))
        intent = str(parsed.get("intent") or "").upper()
        confidence = _parse_confidence(parsed.get("confidence"))
        if confidence is not None:
            router_meta["confidence"] = round(confidence, 3)

        raw_clarify = parsed.get("clarifyCodes")
        if isinstance(raw_clarify, list):
            clarify_codes = [str(c).strip() for c in raw_clarify if isinstance(c, str) and c.strip()]

        wf_code = parsed.get("matchedWorkflowCode")
        if isinstance(wf_code, str) and wf_code.strip():
            wf_clean = wf_code.strip()
            for wf in workflows:
                if wf.workflow_code == wf_clean:
                    matched_wf = wf
                    break
        if isinstance(parsed.get("extractedSlots"), dict):
            extracted_slots = parsed["extractedSlots"]

        if intent == "CLARIFY" and (workflows or kbs):
            need_clarify = True
        elif (
            matched_wf is not None
            and confidence is not None
            and confidence < CLARIFY_CONFIDENCE_THRESHOLD
            and (len(workflows) > 1 or bool(kbs))
        ):
            need_clarify = True
        elif matched_wf is None and intent == "RAG" and kbs:
            use_rag = True
            raw_ids = parsed.get("matchedKbIds")
            if isinstance(raw_ids, list):
                matched_kb_ids = [
                    int(x) for x in raw_ids if isinstance(x, int) and x in allowed_kb_id_set
                ]
    except Exception as exc:  # noqa: BLE001
        matched_wf = None
        router_meta["routerError"] = type(exc).__name__
        router_fallback_notice = (
            "提示：意图路由服务临时异常，本次已自动降级为通用对话模式，未查询企业内部数据或执行业务工作流。"
            "如需办理具体业务，请稍后重试。"
        )

    elapsed_ms = int((time.perf_counter() - started) * 1000)
    if need_clarify:
        clarify_options = _build_clarify_options(
            clarify_codes=clarify_codes,
            matched_wf=matched_wf,
            candidate_workflows=candidate_workflows,
            all_workflows=workflows,
            kbs=kbs,
        )
        if len(clarify_options) >= 2:
            router_meta["clarified"] = True
            return {
                "route": "clarify_intent",
                "matched_workflow_id": None,
                "matched_workflow_version": None,
                "matched_kb_ids": [],
                "matched_slots": extracted_slots,
                "clarify_options": clarify_options,
                "router_fallback_notice": None,
                "router_meta": router_meta,
                "last_node_latency_ms": elapsed_ms,
            }

    if matched_wf is not None:
        return {
            "route": "visual_workflow_dispatch",
            "matched_workflow_id": matched_wf.id,
            "matched_workflow_version": matched_wf.version,
            "matched_kb_ids": [],
            "matched_slots": extracted_slots,
            "clarify_options": [],
            "router_fallback_notice": None,
            "router_meta": router_meta,
            "last_node_latency_ms": elapsed_ms,
        }

    if use_rag:
        return {
            "route": "rag_qa",
            "matched_workflow_id": None,
            "matched_workflow_version": None,
            "matched_kb_ids": matched_kb_ids,
            "matched_slots": {},
            "clarify_options": [],
            "router_fallback_notice": None,
            "router_meta": router_meta,
            "last_node_latency_ms": elapsed_ms,
        }

    return {
        "route": "direct_chat",
        "matched_workflow_id": None,
        "matched_workflow_version": None,
        "matched_kb_ids": [],
        "matched_slots": {},
        "clarify_options": [],
        "router_fallback_notice": router_fallback_notice,
        "router_meta": router_meta,
        "last_node_latency_ms": elapsed_ms,
    }


def _select_route(state: MainGraphState) -> RouteName:
    route = state.get("route") or "direct_chat"
    if route in ("direct_chat", "rag_qa", "visual_workflow_dispatch", "clarify_intent"):
        return route  # type: ignore[return-value]
    return "direct_chat"


def _select_after_clarify(state: MainGraphState) -> ClarifyNextName:
    route = state.get("route") or "response_synthesizer"
    if route in ("visual_workflow_dispatch", "rag_qa", "direct_chat", "response_synthesizer"):
        return route  # type: ignore[return-value]
    return "response_synthesizer"


def _match_clarify_choice(
    reply: str,
    options: list[dict[str, Any]],
) -> dict[str, Any] | None:
    cleaned = (reply or "").strip()
    if not cleaned:
        return None
    if cleaned.isdigit():
        idx = int(cleaned)
        if 1 <= idx <= len(options):
            return options[idx - 1]
    lowered = cleaned.lower()
    for opt in options:
        label = str(opt.get("label") or "").lower()
        code = str(opt.get("workflowCode") or "").lower()
        val = str(opt.get("value") or "").lower()
        if lowered in (label, code, val) or (code and code in lowered):
            return opt
    return None


async def clarify_intent_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Pause with clickable candidate buttons when intent is ambiguous, then dispatch on user pick."""
    started = time.perf_counter()
    _ = config
    options = list(state.get("clarify_options") or [])
    if not options:
        return {
            "route": "direct_chat",
            "last_node_latency_ms": int((time.perf_counter() - started) * 1000),
        }

    lookup_candidates = [
        {
            "index": idx,
            "label": str(opt.get("label") or f"选项 {idx}"),
            "value": str(opt.get("value") or idx),
            "resolvedSlots": {},
        }
        for idx, opt in enumerate(options, start=1)
    ]
    lines = ["您的需求可能对应以下操作，请点击下方选项或回复序号确认："]
    for cand in lookup_candidates:
        lines.append(f"{cand['index']}. {cand['label']}")
    reply_prompt = "\n".join(lines)

    resume_data = interrupt(
        {
            "type": "CLARIFY_INTENT",
            "replyText": reply_prompt,
            "workflow": {
                "status": "LOOKUP_DISAMBIGUATING",
                "templateCode": None,
                "templateName": "意图确认",
                "currentSlotKey": None,
                "currentSlotLabel": None,
                "currentSlotSensitive": False,
                "slots": [],
                "lookupCandidates": lookup_candidates,
                "pendingConfirmation": None,
                "activeWidget": None,
                "stepNames": [],
            },
        }
    )

    elapsed_ms = int((time.perf_counter() - started) * 1000)
    action = str((resume_data or {}).get("action") or "USER_REPLY").upper()
    user_reply = str((resume_data or {}).get("message") or "").strip()

    if action == "CANCEL" or user_reply in ("取消", "算了", "不用了", "cancel"):
        cancel_text = "已取消本次操作选择，请问还有什么可以帮您？"
        return {
            "route": "response_synthesizer",
            "messages": [AIMessage(content=cancel_text)],
            "reply_text": cancel_text,
            "clarify_options": [],
            "workflow_view": None,
            "last_node_latency_ms": elapsed_ms,
        }

    picked = _match_clarify_choice(user_reply, options)
    if picked is not None:
        kind = str(picked.get("kind") or "").upper()
        if kind == "WORKFLOW":
            return {
                "route": "visual_workflow_dispatch",
                "matched_workflow_id": picked.get("workflowId"),
                "matched_workflow_version": picked.get("workflowVersion"),
                "clarify_options": [],
                "last_node_latency_ms": elapsed_ms,
            }
        if kind == "RAG":
            return {
                "route": "rag_qa",
                "matched_kb_ids": [],
                "clarify_options": [],
                "last_node_latency_ms": elapsed_ms,
            }

    extra_msgs: list[AnyMessage] = [HumanMessage(content=user_reply)] if user_reply else []
    return {
        "route": "direct_chat",
        "messages": extra_msgs,
        "clarify_options": [],
        "last_node_latency_ms": elapsed_ms,
    }


async def direct_chat_node(state: MainGraphState, config: RunnableConfig) -> dict[str, Any]:
    """Invoke the resolved LLM with streaming enabled so LangGraph emits live token chunks."""
    started = time.perf_counter()
    cfg = _extract_configurable(config)
    primary_model: RuntimeModelConfig = cfg["primary_model"]
    timeout_seconds = float(cfg.get("llm_timeout_seconds", 90.0))
    model_builder: ModelBuilder = cfg.get("model_builder", build_chat_model)
    page_context: dict[str, Any] = cfg.get("page_context") or {}
    fallback_notice = (state.get("router_fallback_notice") or "").strip()

    chat_model = model_builder(primary_model, timeout_seconds)
    system_prompt = _build_system_prompt(
        source_system_code=state.get("source_system_code", "AI"),
        voice_reply=bool(state.get("voice_reply", False)),
        page_context=page_context,
    )
    if fallback_notice:
        system_prompt += (
            "\n注意：当前企业意图路由临时异常降级，本次未调用任何业务接口也未检索企业知识库，"
            "请如实告知无法查询实时业务数据，严禁编造企业内部账号、配置或执行结果。"
        )
    history = list(state.get("messages") or [])[-MAX_HISTORY_MESSAGES:]
    prompt_messages: list[AnyMessage] = [SystemMessage(content=system_prompt), *history]

    ai_message = await chat_model.ainvoke(prompt_messages, config=config)
    reply_text = extract_text_content(ai_message.content)
    if fallback_notice and "降级" not in reply_text:
        reply_text = f"{fallback_notice}\n\n{reply_text}" if reply_text else fallback_notice
        ai_message = AIMessage(content=reply_text)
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
        recent_history=_extract_recent_history(state, max_messages=6),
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
            "step_count": 0,
            "cancelled": False,
            "node_outputs": {},
            "node_traces": [],
            "citations": [],
            "step_results": [],
        }
        sub_result = await compiled.ainvoke(sub_input, config=config)
        elapsed_ms = int((time.perf_counter() - started) * 1000)
        reply_text = str(sub_result.get("reply_text") or "")
        workflow_status = "CANCELLED" if bool(sub_result.get("cancelled")) else "COMPLETED"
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
            "step_results": list(sub_result.get("step_results") or []),
            "workflow_node_traces": list(sub_result.get("node_traces") or []),
            "citations": list(sub_result.get("citations") or []),
            "workflow_view": {
                "status": workflow_status,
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
    """Build and compile the unified 3-way top-level LangGraph StateGraph."""
    compiler = dsl_compiler or DslWorkflowCompiler()

    builder = StateGraph(MainGraphState)
    builder.add_node("context_loader", context_loader_node)
    builder.add_node("intent_router", intent_router_node)
    builder.add_node("clarify_intent", clarify_intent_node)
    builder.add_node("direct_chat", direct_chat_node)
    builder.add_node("rag_qa", rag_qa_node)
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
            "visual_workflow_dispatch": "visual_workflow_dispatch",
            "clarify_intent": "clarify_intent",
        },
    )
    builder.add_conditional_edges(
        "clarify_intent",
        _select_after_clarify,
        {
            "direct_chat": "direct_chat",
            "rag_qa": "rag_qa",
            "visual_workflow_dispatch": "visual_workflow_dispatch",
            "response_synthesizer": "response_synthesizer",
        },
    )
    builder.add_edge("direct_chat", "response_synthesizer")
    builder.add_edge("rag_qa", "response_synthesizer")
    builder.add_edge("visual_workflow_dispatch", "response_synthesizer")
    builder.add_edge("response_synthesizer", END)

    return builder.compile(checkpointer=checkpointer)
