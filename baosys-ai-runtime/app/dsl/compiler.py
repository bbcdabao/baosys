"""Dynamic JSON DSL -> LangGraph CompiledStateGraph compiler with LRU version cache
and all 8 core enterprise workflow nodes."""

from __future__ import annotations

import asyncio
import hashlib
import json
import re
import time
from collections import OrderedDict
from typing import Any, TypedDict

from langchain_core.messages import HumanMessage, SystemMessage
from langchain_core.runnables import RunnableConfig
from langgraph.checkpoint.base import BaseCheckpointSaver
from langgraph.graph import END, START, StateGraph
from langgraph.types import interrupt

from app.clients.java_executor import JavaExecutorClient
from app.core.llm import ModelBuilder, build_chat_model
from app.dsl.expressions import evaluate_condition, mask_sensitive_preview, render_value
from app.rag.store import RagService
from app.schemas.chat import RuntimeModelConfig

MAX_CACHE_SIZE = 128
MAX_NESTING_DEPTH = 3

CANCEL_KEYWORDS = {"取消", "算了", "不用了", "退出", "放弃", "cancel", "abort", "stop"}
CONFIRM_KEYWORDS = {"确认", "确定", "是的", "好的", "好", "执行", "同意", "yes", "ok", "confirm"}


class WorkflowGuardrailError(RuntimeError):
    """Raised when a workflow violates loop/step or timeout safety guardrails."""

    def __init__(self, code: str, message: str, node_id: str | None = None) -> None:
        super().__init__(message)
        self.code = code
        self.node_id = node_id


class DslGraphState(TypedDict, total=False):
    """Persisted state for a compiled visual workflow subgraph (strictly zero raw secrets)."""

    workflow_id: int
    workflow_code: str
    workflow_version: int
    user_query: str
    inputs: dict[str, Any]
    step_count: int
    cancelled: bool
    node_outputs: dict[str, dict[str, Any]]
    node_traces: list[dict[str, Any]]
    citations: list[dict[str, Any]]
    reply_text: str
    final_output: dict[str, Any]
    model_used: str
    executed: bool
    execution_success: bool | None
    execution_http_status: int | None
    extracted_data: Any
    audit_id: int | None
    step_results: list[dict[str, Any]]


def _cfg(config: RunnableConfig) -> dict[str, Any]:
    return dict(config.get("configurable") or {})


def _parse_json_dict(raw: str) -> dict[str, Any]:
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


def _append_trace(
    existing: list[dict[str, Any]] | None,
    *,
    node_id: str,
    node_type: str,
    label: str,
    state: str,
    latency_ms: int,
    output_preview: dict[str, Any],
    error_message: str | None = None,
) -> list[dict[str, Any]]:
    traces = list(existing or [])
    traces.append(
        {
            "nodeId": node_id,
            "nodeType": node_type,
            "label": label,
            "state": state,
            "latencyMs": latency_ms,
            "outputPreview": mask_sensitive_preview(output_preview),
            "errorMessage": error_message,
        }
    )
    return traces


class DslWorkflowCompiler:
    """Compiles JSON workflow DSLs into LangGraph StateGraphs with LRU `(id, version, hash)` caching."""

    def __init__(self, max_cache_size: int = MAX_CACHE_SIZE) -> None:
        self._max_cache_size = max_cache_size
        self._cache: OrderedDict[tuple[int, int, str], Any] = OrderedDict()

    def compile_cached(
        self,
        *,
        workflow_id: int,
        version: int,
        dsl: dict[str, Any],
        checkpointer: BaseCheckpointSaver | None = None,
    ) -> Any:
        """Compile or return cached CompiledStateGraph for `(workflow_id, version, dsl_hash)`."""
        canonical = json.dumps(dsl, sort_keys=True, ensure_ascii=False)
        dsl_hash = hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:16]

        if checkpointer is None:
            cache_key = (workflow_id, version, dsl_hash)
            cached = self._cache.get(cache_key)
            if cached is not None:
                self._cache.move_to_end(cache_key)
                return cached
            compiled = self._build_graph(dsl, checkpointer=None)
            self._cache[cache_key] = compiled
            if len(self._cache) > self._max_cache_size:
                self._cache.popitem(last=False)
            return compiled

        return self._build_graph(dsl, checkpointer=checkpointer)

    @property
    def cache_size(self) -> int:
        return len(self._cache)

    def _build_graph(
        self,
        dsl: dict[str, Any],
        *,
        checkpointer: BaseCheckpointSaver | None,
    ) -> Any:
        nodes = [n for n in (dsl.get("nodes") or []) if isinstance(n, dict)]
        edges = [e for e in (dsl.get("edges") or []) if isinstance(e, dict)]

        node_map: dict[str, dict[str, Any]] = {str(n["id"]): n for n in nodes if n.get("id")}
        start_nodes = [nid for nid, n in node_map.items() if n.get("type") == "start"]
        if len(start_nodes) != 1:
            raise ValueError(f"Workflow DSL must have exactly 1 start node, found {len(start_nodes)}")
        start_id = start_nodes[0]

        outgoing: dict[str, list[dict[str, Any]]] = {}
        for edge in edges:
            src = str(edge.get("source") or "")
            tgt = str(edge.get("target") or "")
            if src in node_map and tgt in node_map:
                outgoing.setdefault(src, []).append(edge)

        streamable_llm_ids: set[str] = set()
        for nid, node_def in node_map.items():
            if str(node_def.get("type") or "") != "llm":
                continue
            cfg = dict(node_def.get("config") or {})
            if bool(cfg.get("jsonMode", False)):
                continue
            if bool(cfg.get("streamToUser", False)):
                streamable_llm_ids.add(nid)
                continue
            out_targets = [str(e.get("target") or "") for e in outgoing.get(nid, [])]
            if out_targets and all(
                str((node_map.get(t) or {}).get("type") or "") == "end" for t in out_targets
            ):
                streamable_llm_ids.add(nid)

        dsl_settings = dict(dsl.get("settings") or {})
        builder = StateGraph(DslGraphState)
        for nid, node_def in node_map.items():
            builder.add_node(
                nid,
                self._make_node_runner(
                    node_def,
                    dsl_settings,
                    stream_to_user=nid in streamable_llm_ids,
                ),
            )

        builder.add_edge(START, start_id)

        for nid, node_def in node_map.items():
            ntype = str(node_def.get("type") or "")
            if ntype == "end":
                builder.add_edge(nid, END)
                continue

            out_edges = outgoing.get(nid, [])
            if not out_edges:
                builder.add_edge(nid, END)
                continue

            is_non_confirm_human_input = (
                ntype == "human_input"
                and str((node_def.get("config") or {}).get("widgetType") or "TEXT").upper()
                != "CONFIRM_CARD"
            )
            has_conditions = (
                ntype == "condition"
                or is_non_confirm_human_input
                or len(out_edges) > 1
                or any(e.get("condition") for e in out_edges)
            )
            if not has_conditions:
                builder.add_edge(nid, str(out_edges[0]["target"]))
            else:
                path_map: dict[str, Any] = {str(e["target"]): str(e["target"]) for e in out_edges}
                path_map["__END__"] = END
                builder.add_conditional_edges(
                    nid,
                    self._make_branch_router(out_edges, stop_on_cancel=is_non_confirm_human_input),
                    path_map,
                )

        return builder.compile(checkpointer=checkpointer)

    def _make_branch_router(
        self,
        out_edges: list[dict[str, Any]],
        *,
        stop_on_cancel: bool = False,
    ) -> Any:
        conditional_edges = [e for e in out_edges if e.get("condition")]
        default_edges = [e for e in out_edges if e.get("isDefault") or not e.get("condition")]

        def route_fn(state: DslGraphState) -> str:
            if stop_on_cancel and state.get("cancelled"):
                return "__END__"
            ctx = dict(state.get("node_outputs") or {})
            for edge in conditional_edges:
                if evaluate_condition(str(edge.get("condition")), ctx):
                    return str(edge["target"])
            if default_edges:
                return str(default_edges[0]["target"])
            return "__END__"

        return route_fn

    def _make_node_runner(
        self,
        node_def: dict[str, Any],
        dsl_settings: dict[str, Any] | None = None,
        *,
        stream_to_user: bool = False,
    ) -> Any:
        node_id = str(node_def["id"])
        node_type = str(node_def.get("type") or "")
        label = str(node_def.get("label") or node_type)
        node_cfg = dict(node_def.get("config") or {})
        settings = dict(dsl_settings or {})

        if node_type == "start":
            inner = self._build_start_node(node_id, label)
        elif node_type == "llm":
            inner = self._build_llm_node(node_id, label, node_cfg, stream_to_user=stream_to_user)
        elif node_type == "knowledge_retrieval":
            inner = self._build_kb_node(node_id, label, node_cfg)
        elif node_type == "condition":
            inner = self._build_condition_node(node_id, label)
        elif node_type == "human_input":
            inner = self._build_human_input_node(node_id, label, node_cfg)
        elif node_type == "http_api":
            inner = self._build_http_node(node_id, label, node_cfg)
        elif node_type == "sub_workflow":
            inner = self._build_sub_workflow_node(node_id, label, node_cfg)
        elif node_type == "end":
            inner = self._build_end_node(node_id, label, node_cfg)
        else:
            raise ValueError(f"Unsupported workflow node type: {node_type}")

        return self._wrap_guardrails(node_id, node_type, label, inner, settings)

    def _wrap_guardrails(
        self,
        node_id: str,
        node_type: str,
        label: str,
        runner: Any,
        dsl_settings: dict[str, Any],
    ) -> Any:
        dsl_limit = int(dsl_settings.get("recursionLimit") or 30)

        async def guarded(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            cfg = _cfg(config)
            cfg_max = int(cfg.get("max_workflow_steps") or 30)
            max_steps = max(5, min(dsl_limit, cfg_max))
            current_steps = int(state.get("step_count") or 0)
            if current_steps >= max_steps:
                raise WorkflowGuardrailError(
                    "GUARDRAIL_MAX_STEPS",
                    f"工作流触发防死循环护栏：在节点「{label}」({node_id}) 达到最大执行步数上限 {max_steps}",
                    node_id=node_id,
                )

            node_timeout = float(cfg.get("node_timeout_seconds") or 45.0)
            if node_type == "human_input":
                result = await runner(state, config)
            else:
                try:
                    result = await asyncio.wait_for(runner(state, config), timeout=node_timeout)
                except TimeoutError as exc:
                    raise WorkflowGuardrailError(
                        "GUARDRAIL_NODE_TIMEOUT",
                        f"节点「{label}」({node_id}) 执行超过单节点超时上限 {node_timeout:.0f}s",
                        node_id=node_id,
                    ) from exc

            if isinstance(result, dict):
                result["step_count"] = current_steps + 1
            return result

        return guarded

    def _build_start_node(self, node_id: str, label: str) -> Any:
        async def start_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            started = time.perf_counter()
            cfg = _cfg(config)
            outputs = dict(state.get("node_outputs") or {})
            start_data = {
                "userQuery": state.get("user_query") or "",
                "pageContext": cfg.get("page_context") or {},
                **dict(state.get("inputs") or {}),
            }
            outputs[node_id] = start_data
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="start",
                    label=label,
                    state="done",
                    latency_ms=elapsed,
                    output_preview=start_data,
                ),
            }

        return start_node

    def _build_llm_node(
        self,
        node_id: str,
        label: str,
        node_cfg: dict[str, Any],
        *,
        stream_to_user: bool = False,
    ) -> Any:
        async def llm_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            started = time.perf_counter()
            cfg = _cfg(config)
            outputs = dict(state.get("node_outputs") or {})
            role = str(node_cfg.get("modelRole") or "DEFAULT").upper()
            model_cfg: RuntimeModelConfig = (
                cfg.get("fast_model") or cfg["primary_model"]
                if role == "FAST"
                else cfg["primary_model"]
            )
            timeout = float(cfg.get("llm_timeout_seconds", 90.0))
            builder: ModelBuilder = cfg.get("model_builder", build_chat_model)

            rendered_prompt = str(render_value(node_cfg.get("prompt") or "", outputs))
            rendered_sys = str(
                render_value(
                    node_cfg.get("systemPrompt")
                    or "你是 BaoSys 企业级工作流中的智能推理节点，请准确遵循指令完成任务。",
                    outputs,
                )
            )
            json_mode = bool(node_cfg.get("jsonMode", False))
            if json_mode:
                rendered_sys += "\n请严格输出单个合法 JSON 对象，不要附加解释文字。"

            invoke_config: RunnableConfig = config
            if stream_to_user and not json_mode:
                existing_tags = list(config.get("tags") or [])
                if "baosys_stream_output" not in existing_tags:
                    existing_tags.append("baosys_stream_output")
                invoke_config = {**config, "tags": existing_tags}

            model = builder(model_cfg, timeout)
            ai_msg = await model.ainvoke(
                [SystemMessage(content=rendered_sys), HumanMessage(content=rendered_prompt)],
                config=invoke_config,
            )
            text = (ai_msg.content if isinstance(ai_msg.content, str) else str(ai_msg.content)).strip()
            node_out: dict[str, Any] = {"text": text}
            if json_mode:
                parsed = _parse_json_dict(text)
                node_out.update(parsed)
                node_out["json"] = parsed

            outputs[node_id] = node_out
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "model_used": model_cfg.model_name,
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="llm",
                    label=label,
                    state="done",
                    latency_ms=elapsed,
                    output_preview=node_out,
                ),
            }

        return llm_node

    def _build_kb_node(self, node_id: str, label: str, node_cfg: dict[str, Any]) -> Any:
        async def kb_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            started = time.perf_counter()
            cfg = _cfg(config)
            outputs = dict(state.get("node_outputs") or {})
            rag_service: RagService | None = cfg.get("rag_service")
            query = str(
                render_value(
                    node_cfg.get("queryTemplate") or state.get("user_query") or "",
                    outputs,
                )
            ).strip()
            kb_ids = [
                int(x) for x in (node_cfg.get("knowledgeBaseIds") or []) if isinstance(x, (int, str))
            ]
            top_k = int(node_cfg.get("topK") or 3)
            use_rerank = bool(node_cfg.get("useRerank", True))

            hits: list[dict[str, Any]] = []
            if rag_service is not None and query:
                res = await rag_service.search(
                    query=query,
                    account_id=int(cfg["account_id"]),
                    permissions=list(cfg.get("permissions") or []),
                    knowledge_base_ids=kb_ids,
                    top_k=top_k,
                    use_rerank=use_rerank and cfg.get("rerank_model") is not None,
                    embedding_model=cfg.get("embedding_model"),
                    rerank_model=cfg.get("rerank_model"),
                )
                hits = list(res.get("hits") or [])

            context_text = "\n\n".join(
                f"[{h.get('index', idx)}] 《{h.get('documentTitle', '')}》：{h.get('snippet', '')}"
                for idx, h in enumerate(hits, start=1)
            )
            node_out = {"query": query, "context": context_text, "hits": hits, "hitCount": len(hits)}
            outputs[node_id] = node_out
            merged_citations = list(state.get("citations") or []) + hits
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "citations": merged_citations,
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="knowledge_retrieval",
                    label=label,
                    state="done",
                    latency_ms=elapsed,
                    output_preview={"query": query, "hitCount": len(hits)},
                ),
            }

        return kb_node

    def _build_condition_node(self, node_id: str, label: str) -> Any:
        async def condition_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            _ = config
            return {
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="condition",
                    label=label,
                    state="done",
                    latency_ms=0,
                    output_preview={"evaluated": True},
                )
            }

        return condition_node

    def _build_human_input_node(
        self,
        node_id: str,
        label: str,
        node_cfg: dict[str, Any],
    ) -> Any:
        async def human_input_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            started = time.perf_counter()
            cfg = _cfg(config)
            outputs = dict(state.get("node_outputs") or {})
            widget_type = str(node_cfg.get("widgetType") or "TEXT").upper()
            slot_key = str(node_cfg.get("slotKey") or node_id)
            field_label = str(node_cfg.get("label") or label)
            sensitive = bool(node_cfg.get("sensitive", widget_type == "PASSWORD"))
            prompt = str(
                render_value(
                    node_cfg.get("promptTemplate")
                    or node_cfg.get("prompt")
                    or f"请填写「{field_label}」",
                    outputs,
                )
            )

            wf_code = state.get("workflow_code") or "visual_workflow"
            wf_id = state.get("workflow_id")
            wf_ver = state.get("workflow_version")
            template_id = node_cfg.get("templateId") or node_cfg.get("apiTemplateId")
            prefill_raw = render_value(node_cfg.get("prefillMappings") or {}, outputs)
            prefill_values = (
                {str(k): v for k, v in prefill_raw.items() if v is not None and v != ""}
                if isinstance(prefill_raw, dict)
                else {}
            )

            if widget_type == "CONFIRM_CARD":
                workflow_view = {
                    "status": "WAITING_CONFIRM",
                    "templateCode": wf_code,
                    "templateName": label,
                    "currentSlotKey": None,
                    "currentSlotLabel": None,
                    "currentSlotSensitive": False,
                    "slots": [],
                    "lookupCandidates": [],
                    "pendingConfirmation": {
                        "templateCode": wf_code,
                        "templateName": label,
                        "riskLevel": str(node_cfg.get("riskLevel") or "WRITE"),
                        "promptText": prompt,
                        "maskedParams": mask_sensitive_preview(outputs),
                        "slotLabels": {},
                        "stepSummaries": [],
                    },
                    "activeWidget": None,
                    "stepNames": [],
                }
            elif widget_type == "MINI_FORM" or (template_id is not None and node_cfg.get("slotKeys")):
                fields: list[dict[str, Any]] = []
                executor: JavaExecutorClient | None = cfg.get("java_executor")
                slot_keys = [str(k) for k in (node_cfg.get("slotKeys") or []) if str(k).strip()]
                if template_id is not None and executor is not None:
                    try:
                        fields = await executor.load_widget_fields(
                            template_id=int(template_id),
                            slot_keys=slot_keys,
                            current_values=prefill_values,
                            bearer_token=str(cfg.get("bearer_token") or ""),
                            trace_id=str(cfg.get("trace_id") or ""),
                        )
                    except Exception:  # noqa: BLE001
                        fields = []

                if not fields:
                    raw_fields = node_cfg.get("fields") or []
                    for rf in raw_fields:
                        if not isinstance(rf, dict):
                            continue
                        fk = str(rf.get("slotKey") or "").strip()
                        if not fk:
                            continue
                        fwt = str(rf.get("widgetType") or "TEXT").upper()
                        fsens = bool(rf.get("sensitive", fwt == "PASSWORD"))
                        fvtype = str(
                            rf.get("valueType")
                            or (
                                "PASSWORD"
                                if fsens
                                else "NUMBER"
                                if fwt == "NUMBER"
                                else "BOOLEAN"
                                if fwt == "SWITCH"
                                else "STRING_LIST"
                                if fwt in ("MULTI_SELECT", "CHECKBOX_GROUP", "TREE_SELECT")
                                else "STRING"
                            )
                        )
                        fields.append(
                            {
                                "slotKey": fk,
                                "label": str(rf.get("label") or fk),
                                "valueType": fvtype,
                                "widgetType": fwt,
                                "required": bool(rf.get("required", True)),
                                "sensitive": fsens,
                                "placeholder": str(rf.get("prompt") or f"请填写{rf.get('label') or fk}"),
                                "helpText": str(rf.get("prompt") or ""),
                                "currentValue": None if fsens else prefill_values.get(fk),
                                "options": rf.get("options") or [],
                                "validation": rf.get("validation") or {},
                                "allowCustomInput": bool(rf.get("allowCustomInput", False)),
                                "includeParentValue": bool(rf.get("includeParentValue", False)),
                            }
                        )

                slot_views = [
                    {
                        "slotKey": f["slotKey"],
                        "label": f["label"],
                        "valueType": f.get("valueType") or "STRING",
                        "required": bool(f.get("required", True)),
                        "sensitive": bool(f.get("sensitive", False)),
                        "filled": (
                            not bool(f.get("sensitive", False))
                            and f["slotKey"] in prefill_values
                        ),
                        "displayValue": (
                            None
                            if bool(f.get("sensitive", False))
                            else (
                                str(prefill_values[f["slotKey"]])
                                if f["slotKey"] in prefill_values
                                else None
                            )
                        ),
                        "promptQuestion": f.get("helpText") or prompt,
                    }
                    for f in fields
                ]
                first_field = fields[0] if fields else None
                workflow_view = {
                    "status": "SLOT_COLLECTING",
                    "templateCode": wf_code,
                    "templateName": label,
                    "currentSlotKey": first_field["slotKey"] if first_field else slot_key,
                    "currentSlotLabel": first_field["label"] if first_field else field_label,
                    "currentSlotSensitive": bool(first_field.get("sensitive")) if first_field else False,
                    "slots": slot_views,
                    "lookupCandidates": [],
                    "pendingConfirmation": None,
                    "activeWidget": {
                        "mode": "MINI_FORM" if len(fields) > 1 else "SINGLE",
                        "title": field_label,
                        "description": prompt,
                        "submitLabel": "提交参数",
                        "fields": fields,
                    },
                    "stepNames": [],
                }
            else:
                inferred_value_type = (
                    "PASSWORD"
                    if sensitive
                    else "NUMBER"
                    if widget_type == "NUMBER"
                    else "BOOLEAN"
                    if widget_type == "SWITCH"
                    else "STRING_LIST"
                    if widget_type in ("MULTI_SELECT", "CHECKBOX_GROUP", "TREE_SELECT")
                    else "STRING"
                )
                workflow_view = {
                    "status": "SLOT_COLLECTING",
                    "templateCode": wf_code,
                    "templateName": label,
                    "currentSlotKey": slot_key,
                    "currentSlotLabel": field_label,
                    "currentSlotSensitive": sensitive,
                    "slots": [
                        {
                            "slotKey": slot_key,
                            "label": field_label,
                            "valueType": inferred_value_type,
                            "required": True,
                            "sensitive": sensitive,
                            "filled": False,
                            "displayValue": None,
                            "promptQuestion": prompt,
                        }
                    ],
                    "lookupCandidates": [],
                    "pendingConfirmation": None,
                    "activeWidget": {
                        "mode": "SINGLE",
                        "title": field_label,
                        "description": prompt,
                        "submitLabel": "提交",
                        "fields": [
                            {
                                "slotKey": slot_key,
                                "label": field_label,
                                "valueType": inferred_value_type,
                                "widgetType": widget_type,
                                "required": True,
                                "sensitive": sensitive,
                                "placeholder": prompt,
                                "helpText": prompt,
                                "currentValue": None if sensitive else prefill_values.get(slot_key),
                                "options": node_cfg.get("options") or [],
                                "validation": {},
                                "allowCustomInput": False,
                                "includeParentValue": False,
                            }
                        ],
                    },
                    "stepNames": [],
                }

            resume_data = interrupt(
                {
                    "type": "CONFIRM" if widget_type == "CONFIRM_CARD" else "USER_INPUT",
                    "workflowId": wf_id,
                    "workflowVersion": wf_ver,
                    "nodeId": node_id,
                    "replyText": prompt,
                    "workflow": workflow_view,
                }
            )
            resume_dict = resume_data if isinstance(resume_data, dict) else {}
            action = str(resume_dict.get("action") or "USER_REPLY").upper()
            message = str(resume_dict.get("message") or "").strip()

            if widget_type == "CONFIRM_CARD":
                approved = action == "CONFIRM" or (
                    action == "USER_REPLY" and message.lower() in CONFIRM_KEYWORDS
                )
                if action == "CANCEL" or (action == "USER_REPLY" and message.lower() in CANCEL_KEYWORDS):
                    approved = False
                node_out: dict[str, Any] = {
                    "approved": approved,
                    "confirmed": approved,
                    "cancelled": not approved,
                }
            else:
                is_cancelled = action == "CANCEL" or (
                    action == "USER_REPLY" and message.lower() in CANCEL_KEYWORDS
                )
                if is_cancelled:
                    node_out = {"cancelled": True, "filled": False}
                    outputs[node_id] = node_out
                    elapsed = int((time.perf_counter() - started) * 1000)
                    return {
                        "node_outputs": outputs,
                        "cancelled": True,
                        "reply_text": "已取消当前工作流操作，未产生任何数据变更。",
                        "node_traces": _append_trace(
                            state.get("node_traces"),
                            node_id=node_id,
                            node_type="human_input",
                            label=label,
                            state="cancelled",
                            latency_ms=elapsed,
                            output_preview=node_out,
                        ),
                    }
                if widget_type == "MINI_FORM" or (template_id is not None and node_cfg.get("slotKeys")):
                    submitted_vals = (
                        dict(resume_dict.get("values"))
                        if isinstance(resume_dict.get("values"), dict)
                        else {}
                    )
                    submitted_tickets = (
                        dict(resume_dict.get("sensitiveTickets"))
                        if isinstance(resume_dict.get("sensitiveTickets"), dict)
                        else {}
                    )
                    single_ticket = str(resume_dict.get("vaultTicket") or "").strip()
                    single_slot_key = str(resume_dict.get("slotKey") or "").strip()
                    if single_ticket and single_slot_key:
                        submitted_tickets[single_slot_key] = single_ticket

                    merged_form: dict[str, Any] = {**prefill_values, **submitted_vals}
                    merged_form.update(submitted_tickets)
                    node_out = {
                        **merged_form,
                        "values": merged_form,
                        "cancelled": False,
                    }
                    if submitted_tickets:
                        first_ticket = next(iter(submitted_tickets.values()))
                        node_out["vaultTicket"] = str(first_ticket)
                        node_out["ticket"] = str(first_ticket)
                elif sensitive:
                    ticket = (
                        resume_dict.get("vaultTicket")
                        or (resume_dict.get("sensitiveTickets") or {}).get(slot_key)
                        or ""
                    )
                    ticket_str = str(ticket)
                    node_out = {
                        "vaultTicket": ticket_str,
                        "ticket": ticket_str,
                        "filled": ticket_str.startswith("vault://tk_"),
                        "cancelled": False,
                    }
                else:
                    values = (
                        resume_dict.get("values")
                        if isinstance(resume_dict.get("values"), dict)
                        else {}
                    )
                    val = values.get(slot_key) if slot_key in values else message
                    node_out = {"value": val, slot_key: val, "cancelled": False}

            outputs[node_id] = node_out
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "cancelled": False,
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="human_input",
                    label=label,
                    state="done",
                    latency_ms=elapsed,
                    output_preview=node_out,
                ),
            }

        return human_input_node

    def _build_http_node(self, node_id: str, label: str, node_cfg: dict[str, Any]) -> Any:
        async def http_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            started = time.perf_counter()
            cfg = _cfg(config)
            outputs = dict(state.get("node_outputs") or {})
            dry_run = bool(cfg.get("dry_run", False))
            execute_http_in_dry_run = bool(cfg.get("execute_http_in_dry_run", False))

            # Bound API Connector (ApiTemplate) mode: reuse template steps, renderer & audit cleanly.
            raw_template_id = node_cfg.get("apiTemplateId") or node_cfg.get("templateId")
            if raw_template_id is not None and str(raw_template_id).strip():
                template_id = int(raw_template_id)
                rendered_slots = render_value(node_cfg.get("slotMappings") or {}, outputs)
                slot_values = (
                    {str(k): v for k, v in rendered_slots.items() if v is not None}
                    if isinstance(rendered_slots, dict)
                    else {}
                )
                if dry_run and not execute_http_in_dry_run:
                    preview = {
                        "success": True,
                        "httpStatus": 200,
                        "bizCode": None,
                        "dryRunPreview": True,
                        "apiTemplateId": template_id,
                        "apiTemplateCode": str(node_cfg.get("apiTemplateCode") or ""),
                        "slotValuesPreview": mask_sensitive_preview(slot_values),
                        "data": {"mocked": True},
                    }
                    outputs[node_id] = preview
                    elapsed = int((time.perf_counter() - started) * 1000)
                    return {
                        "node_outputs": outputs,
                        "node_traces": _append_trace(
                            state.get("node_traces"),
                            node_id=node_id,
                            node_type="http_api",
                            label=label,
                            state="dry_run_preview",
                            latency_ms=elapsed,
                            output_preview=preview,
                        ),
                    }

                executor: JavaExecutorClient = cfg["java_executor"]
                res = await executor.execute_template_steps(
                    account_id=int(cfg["account_id"]),
                    conversation_id=cfg.get("conversation_id"),
                    session_uuid=str(cfg.get("session_uuid") or cfg.get("thread_id")),
                    template_id=template_id,
                    slot_values=slot_values,
                    bearer_token=str(cfg.get("bearer_token") or ""),
                    llm_model_used=state.get("model_used"),
                    trace_id=str(cfg.get("trace_id") or ""),
                    dry_run=False,
                )
                step_results = list(res.get("stepResults") or [])
                node_out = {
                    "success": bool(res.get("success")),
                    "httpStatus": res.get("httpStatus"),
                    "bizCode": res.get("bizCode"),
                    "data": res.get("extractedData"),
                    "errorMessage": res.get("errorMessage"),
                    "auditId": res.get("auditId"),
                    "stepResults": step_results,
                }
                outputs[node_id] = node_out
                elapsed = int((time.perf_counter() - started) * 1000)
                return {
                    "node_outputs": outputs,
                    "executed": True,
                    "execution_success": node_out["success"],
                    "execution_http_status": node_out["httpStatus"],
                    "extracted_data": node_out["data"],
                    "audit_id": node_out["auditId"],
                    "step_results": step_results,
                    "node_traces": _append_trace(
                        state.get("node_traces"),
                        node_id=node_id,
                        node_type="http_api",
                        label=label,
                        state="done" if node_out["success"] else "error",
                        latency_ms=elapsed,
                        output_preview=node_out,
                        error_message=node_out.get("errorMessage"),
                    ),
                }

            service_code = str(node_cfg.get("targetServiceCode") or "")
            method = str(node_cfg.get("method") or "GET").upper()
            rendered_path = str(render_value(node_cfg.get("path") or "/", outputs))
            rendered_query = {
                str(k): str(v)
                for k, v in (render_value(node_cfg.get("query") or {}, outputs) or {}).items()
                if v is not None
            }
            rendered_headers = {
                str(k): str(v)
                for k, v in (render_value(node_cfg.get("headers") or {}, outputs) or {}).items()
                if v is not None
            }
            raw_body_tpl = node_cfg.get("bodyTemplate")
            rendered_body_obj = render_value(raw_body_tpl, outputs) if raw_body_tpl is not None else None
            sensitive_keys = [str(k) for k in (node_cfg.get("sensitiveKeys") or [])]

            # Build flat slot_values map so Java SafeTemplateRenderer can resolve any vault://tk_ tickets safely
            slot_values = {}
            body_template_str: str | None = None
            if isinstance(rendered_body_obj, dict):
                normalized_body: dict[str, Any] = {}
                for bk, bv in rendered_body_obj.items():
                    if isinstance(bv, str) and bv.startswith("vault://tk_"):
                        slot_values[bk] = bv
                        if bk not in sensitive_keys:
                            sensitive_keys.append(bk)
                        normalized_body[bk] = "{{" + bk + "}}"
                    else:
                        normalized_body[bk] = bv
                body_template_str = json.dumps(normalized_body, ensure_ascii=False)
            elif rendered_body_obj is not None:
                body_template_str = str(rendered_body_obj)

            if dry_run and not execute_http_in_dry_run:
                preview = {
                    "success": True,
                    "httpStatus": 200,
                    "bizCode": None,
                    "dryRunPreview": True,
                    "targetServiceCode": service_code,
                    "method": method,
                    "path": rendered_path,
                    "bodyPreview": mask_sensitive_preview(rendered_body_obj),
                    "data": {"mocked": True},
                }
                outputs[node_id] = preview
                elapsed = int((time.perf_counter() - started) * 1000)
                return {
                    "node_outputs": outputs,
                    "node_traces": _append_trace(
                        state.get("node_traces"),
                        node_id=node_id,
                        node_type="http_api",
                        label=label,
                        state="dry_run_preview",
                        latency_ms=elapsed,
                        output_preview=preview,
                    ),
                }

            executor = cfg["java_executor"]
            res = await executor.execute_http(
                account_id=int(cfg["account_id"]),
                conversation_id=cfg.get("conversation_id"),
                session_uuid=str(cfg.get("session_uuid") or cfg.get("thread_id")),
                target_service_code=service_code,
                action_code=f"{state.get('workflow_code', 'wf')}:{node_id}",
                http_method=method,
                path_template=rendered_path,
                query_template=rendered_query,
                headers_template=rendered_headers,
                body_template=body_template_str,
                slot_values=slot_values,
                sensitive_keys=sensitive_keys,
                response_extract_path=node_cfg.get("responseExtractPath"),
                bearer_token=str(cfg.get("bearer_token") or ""),
                llm_model_used=state.get("model_used"),
                trace_id=str(cfg.get("trace_id") or ""),
                consume_tickets=True,
            )

            node_out = {
                "success": bool(res.get("success")),
                "httpStatus": res.get("httpStatus"),
                "bizCode": res.get("bizCode"),
                "data": res.get("extractedData"),
                "errorMessage": res.get("errorMessage"),
                "auditId": res.get("auditId"),
            }
            outputs[node_id] = node_out
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "executed": True,
                "execution_success": node_out["success"],
                "execution_http_status": node_out["httpStatus"],
                "extracted_data": node_out["data"],
                "audit_id": node_out["auditId"],
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="http_api",
                    label=label,
                    state="done" if node_out["success"] else "error",
                    latency_ms=elapsed,
                    output_preview=node_out,
                    error_message=node_out.get("errorMessage"),
                ),
            }

        return http_node

    def _build_sub_workflow_node(
        self,
        node_id: str,
        label: str,
        node_cfg: dict[str, Any],
    ) -> Any:
        compiler = self

        async def sub_workflow_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            started = time.perf_counter()
            cfg = _cfg(config)
            depth = int(cfg.get("nesting_depth", 0))
            if depth >= MAX_NESTING_DEPTH:
                raise RuntimeError(f"子工作流嵌套深度超过安全上限 ({MAX_NESTING_DEPTH})")

            outputs = dict(state.get("node_outputs") or {})
            target_id = node_cfg.get("subWorkflowId")
            target_code = node_cfg.get("subWorkflowCode")
            available = cfg.get("available_workflows") or []
            target_wf = None
            for wf in available:
                wf_id = wf.id if hasattr(wf, "id") else wf.get("id")
                wf_code = wf.workflow_code if hasattr(wf, "workflow_code") else wf.get("workflowCode")
                if (target_id is not None and int(wf_id) == int(target_id)) or (
                    target_code and str(wf_code) == str(target_code)
                ):
                    target_wf = wf
                    break

            if target_wf is None:
                raise RuntimeError(f"未找到有权访问的目标子工作流: id={target_id}, code={target_code}")

            wf_id = int(target_wf.id if hasattr(target_wf, "id") else target_wf["id"])
            wf_code = str(target_wf.workflow_code if hasattr(target_wf, "workflow_code") else target_wf["workflowCode"])
            wf_ver = int(target_wf.version if hasattr(target_wf, "version") else target_wf.get("version", 1))
            wf_dsl = target_wf.dsl if hasattr(target_wf, "dsl") else target_wf["dsl"]

            compiled_child = compiler.compile_cached(workflow_id=wf_id, version=wf_ver, dsl=wf_dsl)
            mapped_inputs = render_value(node_cfg.get("inputMappings") or {}, outputs)
            child_query = str(
                render_value(node_cfg.get("queryTemplate") or state.get("user_query") or "", outputs)
            )
            child_cfg = {
                **config,
                "configurable": {**cfg, "nesting_depth": depth + 1},
            }
            child_res = await compiled_child.ainvoke(
                {
                    "workflow_id": wf_id,
                    "workflow_code": wf_code,
                    "workflow_version": wf_ver,
                    "user_query": child_query,
                    "inputs": mapped_inputs if isinstance(mapped_inputs, dict) else {},
                    "node_outputs": {},
                    "node_traces": [],
                    "citations": [],
                },
                config=child_cfg,
            )
            node_out = {
                "replyText": child_res.get("reply_text") or "",
                "output": child_res.get("final_output") or {},
            }
            outputs[node_id] = node_out
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "citations": list(state.get("citations") or []) + list(child_res.get("citations") or []),
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="sub_workflow",
                    label=label,
                    state="done",
                    latency_ms=elapsed,
                    output_preview=node_out,
                ),
            }

        return sub_workflow_node

    def _build_end_node(self, node_id: str, label: str, node_cfg: dict[str, Any]) -> Any:
        async def end_node(state: DslGraphState, config: RunnableConfig) -> dict[str, Any]:
            _ = config
            started = time.perf_counter()
            outputs = dict(state.get("node_outputs") or {})
            reply_template = node_cfg.get("replyTemplate")
            if reply_template:
                reply_text = str(render_value(reply_template, outputs)).strip()
            else:
                reply_text = ""
                for val in reversed(list(outputs.values())):
                    if isinstance(val, dict) and val.get("text"):
                        reply_text = str(val["text"]).strip()
                        break

            final_output = render_value(node_cfg.get("outputMappings") or {}, outputs)
            if not isinstance(final_output, dict):
                final_output = {"result": final_output}
            final_output.setdefault("replyText", reply_text)

            outputs[node_id] = final_output
            elapsed = int((time.perf_counter() - started) * 1000)
            return {
                "node_outputs": outputs,
                "reply_text": reply_text,
                "final_output": final_output,
                "node_traces": _append_trace(
                    state.get("node_traces"),
                    node_id=node_id,
                    node_type="end",
                    label=label,
                    state="done",
                    latency_ms=elapsed,
                    output_preview=final_output,
                ),
            }

        return end_node
