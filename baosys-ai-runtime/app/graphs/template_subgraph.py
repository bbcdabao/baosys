"""Dynamic LangGraph Subgraph and Tool factory for BaoSys API templates.

Security invariant:
- Password/sensitive slot plaintexts NEVER enter LangGraph State or LLM prompts.
- Only anonymous vault tickets (vault://tk_...) are stored in `sensitive_tickets` and
  forwarded to the Java controlled executor for in-memory resolution and immediate destruction.
"""

from __future__ import annotations

import json
import re
from typing import Any, Literal, TypedDict

from langchain_core.messages import HumanMessage, SystemMessage
from langchain_core.runnables import RunnableConfig
from langgraph.graph import END, START, StateGraph
from langgraph.types import interrupt

from app.clients.java_executor import JavaExecutorClient
from app.core.llm import ModelBuilder, build_chat_model
from app.schemas.chat import (
    RuntimeErrorRecoveryRule,
    RuntimeModelConfig,
    RuntimeTemplateSlot,
    RuntimeTemplateSpec,
)

CANCEL_KEYWORDS = {
    "取消", "算了", "不用了", "不创建了", "不执行了", "退出", "放弃", "cancel", "abort", "stop",
}
CONFIRM_KEYWORDS = {
    "确认", "确定", "是的", "好的", "好", "执行", "同意", "创建吧", "确认执行", "yes", "ok", "confirm",
}
_PLACEHOLDER_RE = re.compile(r"\{\{\s*([A-Za-z][A-Za-z0-9_]*)\s*\}\}")
_CHOICE_INDEX_RE = re.compile(r"(\d+)")


class TemplateSubgraphState(TypedDict, total=False):
    """Persisted state for a single API template workflow execution (zero secrets)."""

    template_id: int
    user_input: str
    collected_slots: dict[str, Any]
    sensitive_tickets: dict[str, str]
    lookup_candidates: list[dict[str, Any]]
    pending_lookup_slot: str | None
    editing_slot_key: str | None
    status: str
    confirmed: bool
    cancelled: bool
    next_action: str
    current_slot_key: str | None
    retry_hint: str | None
    last_resume_payload: dict[str, Any] | None
    reply_text: str
    executed: bool
    execution_success: bool | None
    execution_http_status: int | None
    extracted_data: Any
    audit_id: int | None
    step_results: list[dict[str, Any]]
    workflow_view: dict[str, Any] | None
    model_used: str


def _cfg(config: RunnableConfig) -> dict[str, Any]:
    return dict(config.get("configurable") or {})


def _find_template(config: RunnableConfig, template_id: int) -> RuntimeTemplateSpec:
    templates: list[RuntimeTemplateSpec] = _cfg(config).get("available_templates") or []
    for tpl in templates:
        if tpl.id == template_id:
            return tpl
    raise ValueError(f"Authorized API template not found in runtime context: id={template_id}")


def _sorted_slots(template: RuntimeTemplateSpec) -> list[RuntimeTemplateSlot]:
    return sorted(template.slots, key=lambda s: (s.ask_order, s.slot_key))


def _is_slot_filled(
    slot: RuntimeTemplateSlot,
    collected: dict[str, Any],
    tickets: dict[str, str],
) -> bool:
    if slot.sensitive:
        ticket = tickets.get(slot.slot_key)
        return isinstance(ticket, str) and ticket.startswith("vault://tk_")
    if slot.slot_key in collected and collected[slot.slot_key] is not None:
        val = collected[slot.slot_key]
        if isinstance(val, str):
            return bool(val.strip())
        if isinstance(val, list):
            return len(val) > 0 or not slot.required
        return True
    return False


def _validate_slot_value(slot: RuntimeTemplateSlot, raw_value: Any) -> tuple[Any, str | None]:
    if raw_value is None:
        if slot.required:
            return None, f"「{slot.label}」为必填项，请提供有效值。"
        return None, None

    value = raw_value
    vtype = (slot.value_type or "STRING").upper()
    if vtype == "INTEGER":
        try:
            value = int(str(raw_value).strip())
        except (TypeError, ValueError):
            return None, f"「{slot.label}」需要填写整数。"
    elif vtype == "NUMBER":
        try:
            value = float(str(raw_value).strip())
        except (TypeError, ValueError):
            return None, f"「{slot.label}」需要填写数字。"
    elif vtype == "BOOLEAN":
        if isinstance(raw_value, bool):
            value = raw_value
        else:
            lowered = str(raw_value).strip().lower()
            if lowered in ("true", "1", "yes", "是", "开启", "启用"):
                value = True
            elif lowered in ("false", "0", "no", "否", "关闭", "停用"):
                value = False
            else:
                return None, f"「{slot.label}」请选择 是/否。"
    elif vtype in ("STRING_LIST", "ARRAY"):
        if isinstance(raw_value, list):
            value = [str(item).strip() for item in raw_value if str(item).strip()]
        else:
            value = [p.strip() for p in re.split(r"[,，、\s]+", str(raw_value)) if p.strip()]
    else:
        value = str(raw_value).strip()
        if slot.required and not value:
            return None, f"「{slot.label}」不能为空。"

    validation = slot.validation or {}
    if isinstance(value, str):
        pattern = validation.get("pattern") or validation.get("regex")
        if isinstance(pattern, str) and pattern.strip():
            if not re.match(pattern, value):
                hint = validation.get("message") or f"「{slot.label}」格式不符合要求，请重新输入。"
                return None, str(hint)
        min_len = validation.get("minLength")
        if isinstance(min_len, int) and len(value) < min_len:
            return None, f"「{slot.label}」长度不能少于 {min_len} 个字符。"
        max_len = validation.get("maxLength")
        if isinstance(max_len, int) and len(value) > max_len:
            return None, f"「{slot.label}」长度不能超过 {max_len} 个字符。"
    return value, None


def _render_simple_template(
    template_str: str | None,
    collected: dict[str, Any],
    tickets: dict[str, str],
    fallback: str,
) -> str:
    if not template_str or not template_str.strip():
        return fallback

    def _replace(match: re.Match[str]) -> str:
        key = match.group(1)
        if key in tickets:
            return "******"
        val = collected.get(key)
        if val is None:
            return ""
        if isinstance(val, list):
            return "、".join(str(x) for x in val)
        return str(val)

    return _PLACEHOLDER_RE.sub(_replace, template_str)


def _extract_json_object(raw_text: str) -> dict[str, Any]:
    cleaned = raw_text.strip()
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


async def _llm_extract_slots(
    template: RuntimeTemplateSpec,
    user_text: str,
    focus_slot_key: str | None,
    config: RunnableConfig,
) -> tuple[dict[str, Any], str | None, str]:
    """Use fast/primary LLM to extract non-sensitive slot values and optional lookup keyword."""
    cfg = _cfg(config)
    model_cfg: RuntimeModelConfig = cfg.get("fast_model") or cfg["primary_model"]
    timeout = float(cfg.get("llm_timeout_seconds", 90.0))
    builder: ModelBuilder = cfg.get("model_builder", build_chat_model)

    non_sensitive_slots = [s for s in _sorted_slots(template) if not s.sensitive]
    if not non_sensitive_slots or not user_text.strip():
        return {}, None, model_cfg.model_name

    slot_desc = [
        {
            "slotKey": s.slot_key,
            "label": s.label,
            "valueType": s.value_type,
            "required": s.required,
            "extractHint": s.extract_hint or "",
            "hasLookup": s.has_lookup,
        }
        for s in non_sensitive_slots
    ]
    system_prompt = (
        "你是企业级 AI 槽位参数提取器。请严格输出单个 JSON 对象，不要输出任何额外解释。\n"
        '格式：{"slots": {slotKey: value}, "lookupKeyword": null 或字符串}\n'
        "规则：\n"
        "1. 仅提取用户明确说出的非敏感参数，严禁编造或猜测未提及的值；\n"
        "2. 密码等敏感字段绝不提取；\n"
        "3. 如果用户提到了某个模糊人名/关键词用于查表消歧，放入 lookupKeyword。"
    )
    user_prompt = (
        f"目标操作：{template.name}（{template.intent_description}）\n"
        f"当前聚焦槽位：{focus_slot_key or '无'}\n"
        f"参数定义：{json.dumps(slot_desc, ensure_ascii=False)}\n"
        f"用户输入：{user_text}"
    )

    try:
        model = builder(model_cfg, timeout)
        msg = await model.ainvoke(
            [SystemMessage(content=system_prompt), HumanMessage(content=user_prompt)]
        )
        raw = msg.content if isinstance(msg.content, str) else str(msg.content)
        parsed = _extract_json_object(raw)
        extracted = parsed.get("slots") if isinstance(parsed.get("slots"), dict) else {}
        lookup_kw = parsed.get("lookupKeyword")
        kw_str = str(lookup_kw).strip() if lookup_kw is not None and str(lookup_kw).strip() else None
        return extracted, kw_str, model_cfg.model_name
    except Exception:  # noqa: BLE001
        return {}, None, model_cfg.model_name


def _build_workflow_view(
    template: RuntimeTemplateSpec,
    status: str,
    collected: dict[str, Any],
    tickets: dict[str, str],
    current_slot: RuntimeTemplateSlot | None,
    lookup_candidates: list[dict[str, Any]],
    pending_confirmation: dict[str, Any] | None,
    active_widget: dict[str, Any] | None,
) -> dict[str, Any]:
    slot_views: list[dict[str, Any]] = []
    for slot in _sorted_slots(template):
        filled = _is_slot_filled(slot, collected, tickets)
        if slot.sensitive:
            display_val = "******（已安全录入）" if filled else None
        elif filled:
            raw = collected.get(slot.slot_key)
            display_val = "、".join(str(x) for x in raw) if isinstance(raw, list) else str(raw)
        else:
            display_val = None
        slot_views.append(
            {
                "slotKey": slot.slot_key,
                "label": slot.label,
                "valueType": slot.value_type,
                "required": slot.required,
                "sensitive": slot.sensitive,
                "filled": filled,
                "displayValue": display_val,
                "promptQuestion": slot.prompt_question,
            }
        )

    return {
        "status": status,
        "templateCode": template.template_code,
        "templateName": template.name,
        "currentSlotKey": current_slot.slot_key if current_slot else None,
        "currentSlotLabel": current_slot.label if current_slot else None,
        "currentSlotSensitive": bool(current_slot.sensitive) if current_slot else False,
        "slots": slot_views,
        "lookupCandidates": lookup_candidates,
        "pendingConfirmation": pending_confirmation,
        "activeWidget": active_widget,
        "stepNames": list(template.step_names),
    }


def _build_confirmation_card(
    template: RuntimeTemplateSpec,
    collected: dict[str, Any],
    tickets: dict[str, str],
) -> dict[str, Any]:
    masked_params: dict[str, Any] = {}
    slot_labels: dict[str, str] = {}
    for slot in _sorted_slots(template):
        slot_labels[slot.slot_key] = slot.label
        if slot.sensitive:
            if slot.slot_key in tickets:
                masked_params[slot.slot_key] = "******（已安全录入）"
        elif slot.slot_key in collected:
            masked_params[slot.slot_key] = collected[slot.slot_key]

    default_prompt = f"即将执行「{template.name}」，请核对上方参数，确认执行吗？"
    prompt_text = _render_simple_template(
        template.confirm_prompt_template,
        collected,
        tickets,
        default_prompt,
    )
    return {
        "templateCode": template.template_code,
        "templateName": template.name,
        "riskLevel": template.risk_level,
        "promptText": prompt_text,
        "maskedParams": masked_params,
        "slotLabels": slot_labels,
        "stepSummaries": list(template.step_names),
    }


def _match_error_recovery(
    template: RuntimeTemplateSpec,
    http_status: int | None,
    biz_code: str | None,
    error_message: str | None,
) -> RuntimeErrorRecoveryRule | None:
    for rule in template.error_recovery_rules:
        if rule.http_status is not None and rule.http_status != http_status:
            continue
        if rule.biz_code and (not biz_code or rule.biz_code.lower() != biz_code.lower()):
            continue
        if rule.message_regex:
            if not error_message or not re.search(rule.message_regex, error_message, re.IGNORECASE):
                continue
        return rule
    return None


async def _initial_extract_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    collected = dict(state.get("collected_slots") or {})
    tickets = dict(state.get("sensitive_tickets") or {})
    user_text = (state.get("user_input") or "").strip()

    # Pre-populate non-sensitive defaults for optional slots when declared
    for slot in _sorted_slots(template):
        if (
            not slot.sensitive
            and slot.default_value is not None
            and slot.slot_key not in collected
        ):
            collected[slot.slot_key] = slot.default_value

    extracted, lookup_kw, model_used = await _llm_extract_slots(
        template=template,
        user_text=user_text,
        focus_slot_key=None,
        config=config,
    )

    slot_map = {s.slot_key: s for s in template.slots}
    for key, val in extracted.items():
        slot = slot_map.get(key)
        if slot is None or slot.sensitive:
            continue
        validated, err = _validate_slot_value(slot, val)
        if err is None and validated is not None:
            collected[key] = validated

    # If a lookup slot is missing and user provided a lookup keyword, query Java executor now
    lookup_candidates: list[dict[str, Any]] = []
    pending_lookup_slot: str | None = None
    if lookup_kw:
        for slot in _sorted_slots(template):
            if slot.has_lookup and not _is_slot_filled(slot, collected, tickets):
                executor: JavaExecutorClient | None = _cfg(config).get("java_executor")
                if executor is not None:
                    candidates = await executor.execute_lookup(
                        account_id=int(_cfg(config)["account_id"]),
                        conversation_id=_cfg(config).get("conversation_id"),
                        template_id=template.id,
                        slot_key=slot.slot_key,
                        keyword=lookup_kw,
                        bearer_token=str(_cfg(config).get("bearer_token") or ""),
                        trace_id=str(_cfg(config).get("trace_id") or ""),
                    )
                    if len(candidates) == 1:
                        resolved_map = candidates[0].get("resolvedSlots") or {}
                        for rk, rv in resolved_map.items():
                            if rk in slot_map and not slot_map[rk].sensitive:
                                collected[rk] = rv
                    elif len(candidates) > 1:
                        lookup_candidates = candidates
                        pending_lookup_slot = slot.slot_key
                break

    return {
        "collected_slots": collected,
        "sensitive_tickets": tickets,
        "lookup_candidates": lookup_candidates,
        "pending_lookup_slot": pending_lookup_slot,
        "model_used": model_used,
    }


async def _evaluate_next_step_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    if state.get("cancelled"):
        return {"next_action": "cancel", "status": "CANCELLED"}

    collected = dict(state.get("collected_slots") or {})
    tickets = dict(state.get("sensitive_tickets") or {})
    candidates = list(state.get("lookup_candidates") or [])

    if candidates:
        return {
            "next_action": "wait_input",
            "status": "LOOKUP_DISAMBIGUATING",
            "current_slot_key": state.get("pending_lookup_slot"),
        }

    editing_key = state.get("editing_slot_key")
    if editing_key:
        return {
            "next_action": "wait_input",
            "status": "SLOT_COLLECTING",
            "current_slot_key": editing_key,
        }

    for slot in _sorted_slots(template):
        if slot.required and not _is_slot_filled(slot, collected, tickets):
            return {
                "next_action": "wait_input",
                "status": "SLOT_COLLECTING",
                "current_slot_key": slot.slot_key,
            }

    if template.confirm_required and not state.get("confirmed"):
        return {
            "next_action": "wait_confirm",
            "status": "WAITING_CONFIRM",
            "current_slot_key": None,
        }

    return {
        "next_action": "execute",
        "status": "EXECUTING",
        "current_slot_key": None,
    }


def _route_after_evaluate(
    state: TemplateSubgraphState,
) -> Literal["wait_input", "wait_confirm", "execute", "cancel"]:
    action = state.get("next_action") or "execute"
    if action in ("wait_input", "wait_confirm", "execute", "cancel"):
        return action  # type: ignore[return-value]
    return "execute"


async def _wait_user_input_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    collected = dict(state.get("collected_slots") or {})
    tickets = dict(state.get("sensitive_tickets") or {})
    candidates = list(state.get("lookup_candidates") or [])
    status = state.get("status") or "SLOT_COLLECTING"
    current_key = state.get("current_slot_key")
    retry_hint = state.get("retry_hint")

    slot_map = {s.slot_key: s for s in template.slots}
    current_slot = slot_map.get(current_key) if current_key else None

    active_widget: dict[str, Any] | None = None
    if status == "LOOKUP_DISAMBIGUATING" and candidates:
        lines = [f"{c.get('index')}. {c.get('label')}" for c in candidates]
        reply_text = (
            (f"{retry_hint}\n" if retry_hint else "")
            + f"找到多条匹配记录，请回复序号或点击下方候选项选择：\n"
            + "\n".join(lines)
        )
    elif current_slot is not None:
        executor: JavaExecutorClient | None = _cfg(config).get("java_executor")
        target_slot_keys = [current_slot.slot_key]
        widget_mode = "SINGLE"

        # Support MINI_FORM collection strategy when multiple missing slots can be grouped
        if (
            not state.get("editing_slot_key")
            and (template.collection_strategy or "").upper() == "MINI_FORM"
            and current_slot.can_group_in_mini_form
        ):
            missing_groupable = [
                s.slot_key
                for s in _sorted_slots(template)
                if s.required
                and not _is_slot_filled(s, collected, tickets)
                and s.can_group_in_mini_form
            ]
            if len(missing_groupable) > 1:
                target_slot_keys = missing_groupable
                widget_mode = "MINI_FORM"

        fields: list[dict[str, Any]] = []
        if executor is not None:
            try:
                fields = await executor.load_widget_fields(
                    template_id=template.id,
                    slot_keys=target_slot_keys,
                    current_values=collected,
                    bearer_token=str(_cfg(config).get("bearer_token") or ""),
                    trace_id=str(_cfg(config).get("trace_id") or ""),
                )
            except Exception:  # noqa: BLE001
                fields = []

        if fields:
            active_widget = {
                "mode": widget_mode,
                "title": template.name if widget_mode == "MINI_FORM" else current_slot.label,
                "description": retry_hint or current_slot.prompt_question or f"请填写{current_slot.label}",
                "submitLabel": "提交参数",
                "fields": fields,
            }

        question = current_slot.prompt_question or (
            f"请在下方的安全输入框中输入「{current_slot.label}」。"
            if current_slot.sensitive
            else f"请告诉我「{current_slot.label}」是什么？"
        )
        reply_text = f"{retry_hint}\n{question}" if retry_hint else question
    else:
        reply_text = retry_hint or "请补充所需参数。"

    workflow_view = _build_workflow_view(
        template=template,
        status=status,
        collected=collected,
        tickets=tickets,
        current_slot=current_slot,
        lookup_candidates=candidates,
        pending_confirmation=None,
        active_widget=active_widget,
    )

    resume_payload = interrupt(
        {
            "type": "USER_INPUT",
            "templateId": template.id,
            "replyText": reply_text,
            "workflow": workflow_view,
        }
    )
    return {"last_resume_payload": resume_payload if isinstance(resume_payload, dict) else {}}


async def _wait_confirm_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    collected = dict(state.get("collected_slots") or {})
    tickets = dict(state.get("sensitive_tickets") or {})
    confirm_card = _build_confirmation_card(template, collected, tickets)
    workflow_view = _build_workflow_view(
        template=template,
        status="WAITING_CONFIRM",
        collected=collected,
        tickets=tickets,
        current_slot=None,
        lookup_candidates=[],
        pending_confirmation=confirm_card,
        active_widget=None,
    )

    resume_payload = interrupt(
        {
            "type": "CONFIRM",
            "templateId": template.id,
            "replyText": confirm_card["promptText"],
            "workflow": workflow_view,
        }
    )
    return {"last_resume_payload": resume_payload if isinstance(resume_payload, dict) else {}}


async def _apply_user_resume_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    collected = dict(state.get("collected_slots") or {})
    tickets = dict(state.get("sensitive_tickets") or {})
    candidates = list(state.get("lookup_candidates") or [])
    slot_map = {s.slot_key: s for s in template.slots}

    resume = dict(state.get("last_resume_payload") or {})
    action = str(resume.get("action") or "USER_REPLY").upper()
    message = str(resume.get("message") or "").strip()

    if action == "CANCEL" or (action == "USER_REPLY" and message.lower() in CANCEL_KEYWORDS):
        return {
            "cancelled": True,
            "retry_hint": None,
            "editing_slot_key": None,
            "last_resume_payload": None,
        }

    if action == "CONFIRM":
        return {
            "confirmed": True,
            "retry_hint": None,
            "editing_slot_key": None,
            "last_resume_payload": None,
        }

    if action == "EDIT_SLOT":
        edit_key = str(resume.get("slotKey") or "").strip()
        if edit_key in slot_map:
            return {
                "confirmed": False,
                "editing_slot_key": edit_key,
                "retry_hint": f"好的，请重新输入「{slot_map[edit_key].label}」。",
                "last_resume_payload": None,
            }

    if action == "SECURE_SLOT":
        slot_key = str(resume.get("slotKey") or state.get("current_slot_key") or "").strip()
        vault_ticket = str(resume.get("vaultTicket") or "").strip()
        if slot_key in slot_map and vault_ticket.startswith("vault://tk_"):
            tickets[slot_key] = vault_ticket
            return {
                "sensitive_tickets": tickets,
                "editing_slot_key": None,
                "retry_hint": None,
                "last_resume_payload": None,
            }
        return {
            "retry_hint": "安全参数录入无效，请重新通过密码框提交。",
            "last_resume_payload": None,
        }

    if action == "WIDGET_INPUT":
        values = resume.get("values") if isinstance(resume.get("values"), dict) else {}
        sensitive_tickets = (
            resume.get("sensitiveTickets")
            if isinstance(resume.get("sensitiveTickets"), dict)
            else {}
        )
        errors: list[str] = []
        for k, v in values.items():
            slot = slot_map.get(k)
            if slot is None or slot.sensitive:
                continue
            validated, err = _validate_slot_value(slot, v)
            if err:
                errors.append(err)
            elif validated is not None:
                collected[k] = validated
        for sk, ticket in sensitive_tickets.items():
            if sk in slot_map and isinstance(ticket, str) and ticket.startswith("vault://tk_"):
                tickets[sk] = ticket
        return {
            "collected_slots": collected,
            "sensitive_tickets": tickets,
            "editing_slot_key": None if not errors else state.get("editing_slot_key"),
            "retry_hint": "；".join(errors) if errors else None,
            "last_resume_payload": None,
        }

    # Natural language USER_REPLY
    current_status = state.get("status") or "SLOT_COLLECTING"
    if current_status == "WAITING_CONFIRM":
        if message.lower() in CONFIRM_KEYWORDS:
            return {
                "confirmed": True,
                "retry_hint": None,
                "last_resume_payload": None,
            }
        return {
            "retry_hint": "请点击「确认执行」或回复“确认”继续，也可以回复“取消”终止操作。",
            "last_resume_payload": None,
        }

    if current_status == "LOOKUP_DISAMBIGUATING" and candidates:
        matched: dict[str, Any] | None = None
        idx_match = _CHOICE_INDEX_RE.search(message)
        if idx_match:
            wanted = int(idx_match.group(1))
            for cand in candidates:
                if int(cand.get("index") or 0) == wanted:
                    matched = cand
                    break
        if matched is None:
            for cand in candidates:
                if message and message.lower() in str(cand.get("label") or "").lower():
                    matched = cand
                    break
        if matched is not None:
            resolved_slots = matched.get("resolvedSlots") or {}
            for rk, rv in resolved_slots.items():
                if rk in slot_map and not slot_map[rk].sensitive:
                    collected[rk] = rv
            return {
                "collected_slots": collected,
                "lookup_candidates": [],
                "pending_lookup_slot": None,
                "retry_hint": None,
                "last_resume_payload": None,
            }
        return {
            "retry_hint": "未识别到所选序号，请回复对应数字序号或直接点击候选按钮。",
            "last_resume_payload": None,
        }

    # Normal slot collecting via natural language
    focus_key = state.get("editing_slot_key") or state.get("current_slot_key")
    focus_slot = slot_map.get(focus_key) if focus_key else None
    if focus_slot is not None and focus_slot.sensitive:
        return {
            "retry_hint": f"「{focus_slot.label}」属于敏感信息，请务必通过下方的安全掩码输入框提交。",
            "last_resume_payload": None,
        }

    if focus_slot is not None and focus_slot.has_lookup:
        executor: JavaExecutorClient | None = _cfg(config).get("java_executor")
        if executor is not None and message:
            found = await executor.execute_lookup(
                account_id=int(_cfg(config)["account_id"]),
                conversation_id=_cfg(config).get("conversation_id"),
                template_id=template.id,
                slot_key=focus_slot.slot_key,
                keyword=message,
                bearer_token=str(_cfg(config).get("bearer_token") or ""),
                trace_id=str(_cfg(config).get("trace_id") or ""),
            )
            if len(found) == 1:
                for rk, rv in (found[0].get("resolvedSlots") or {}).items():
                    if rk in slot_map and not slot_map[rk].sensitive:
                        collected[rk] = rv
                return {
                    "collected_slots": collected,
                    "editing_slot_key": None,
                    "retry_hint": None,
                    "last_resume_payload": None,
                }
            if len(found) > 1:
                return {
                    "lookup_candidates": found,
                    "pending_lookup_slot": focus_slot.slot_key,
                    "retry_hint": None,
                    "last_resume_payload": None,
                }

    extracted, _, model_used = await _llm_extract_slots(
        template=template,
        user_text=message,
        focus_slot_key=focus_key,
        config=config,
    )
    errors: list[str] = []
    updated_any = False
    for k, v in extracted.items():
        slot = slot_map.get(k)
        if slot is None or slot.sensitive:
            continue
        validated, err = _validate_slot_value(slot, v)
        if err:
            errors.append(err)
        elif validated is not None:
            collected[k] = validated
            updated_any = True

    if not updated_any and focus_slot is not None and message:
        validated, err = _validate_slot_value(focus_slot, message)
        if err:
            errors.append(err)
        elif validated is not None:
            collected[focus_slot.slot_key] = validated

    return {
        "collected_slots": collected,
        "editing_slot_key": None if not errors else state.get("editing_slot_key"),
        "retry_hint": "；".join(errors) if errors else None,
        "last_resume_payload": None,
        "model_used": model_used,
    }


async def _execute_template_steps_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    cfg = _cfg(config)
    executor: JavaExecutorClient = cfg["java_executor"]

    merged_values: dict[str, Any] = dict(state.get("collected_slots") or {})
    merged_values.update(state.get("sensitive_tickets") or {})

    result = await executor.execute_template_steps(
        account_id=int(cfg["account_id"]),
        conversation_id=cfg.get("conversation_id"),
        session_uuid=str(cfg.get("session_uuid") or cfg.get("thread_id")),
        template_id=template.id,
        slot_values=merged_values,
        bearer_token=str(cfg.get("bearer_token") or ""),
        llm_model_used=state.get("model_used"),
        trace_id=str(cfg.get("trace_id") or ""),
        dry_run=False,
    )

    success = bool(result.get("success"))
    http_status = result.get("httpStatus")
    biz_code = result.get("bizCode")
    error_message = result.get("errorMessage")
    expired_key = result.get("expiredSensitiveSlotKey")

    # Handle expired vault ticket -> re-collect sensitive slot without losing other slots
    if expired_key:
        tickets = dict(state.get("sensitive_tickets") or {})
        tickets.pop(str(expired_key), None)
        return {
            "sensitive_tickets": tickets,
            "confirmed": False,
            "editing_slot_key": str(expired_key),
            "retry_hint": error_message or "敏感密码已过期，请重新输入。",
            "next_action": "recover",
            "executed": False,
        }

    # Handle business error recovery rule (e.g. HTTP 409 username already exists)
    if not success:
        rule = _match_error_recovery(template, http_status, biz_code, error_message)
        if rule is not None:
            collected = dict(state.get("collected_slots") or {})
            tickets = dict(state.get("sensitive_tickets") or {})
            collected.pop(rule.target_slot_key, None)
            tickets.pop(rule.target_slot_key, None)
            return {
                "collected_slots": collected,
                "sensitive_tickets": tickets,
                "confirmed": False,
                "editing_slot_key": rule.target_slot_key,
                "retry_hint": rule.retry_prompt,
                "next_action": "recover",
                "executed": False,
            }

    return {
        "next_action": "format",
        "executed": True,
        "execution_success": success,
        "execution_http_status": http_status,
        "extracted_data": result.get("extractedData"),
        "audit_id": result.get("auditId"),
        "step_results": list(result.get("stepResults") or []),
        "retry_hint": error_message if not success else None,
        "status": "COMPLETED",
    }


def _route_after_execute(state: TemplateSubgraphState) -> Literal["recover", "format"]:
    if state.get("next_action") == "recover":
        return "recover"
    return "format"


async def _format_reply_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    collected = dict(state.get("collected_slots") or {})
    tickets = dict(state.get("sensitive_tickets") or {})
    success = bool(state.get("execution_success"))
    extracted = state.get("extracted_data")
    err_msg = state.get("retry_hint")

    if not success:
        reply_text = f"执行「{template.name}」失败：{err_msg or '下游服务返回异常'}。"
        model_used = state.get("model_used") or ""
    elif (template.reply_mode or "").upper() == "DIRECT_TEMPLATE" and template.direct_reply_template:
        reply_text = _render_simple_template(
            template.direct_reply_template,
            collected,
            tickets,
            f"「{template.name}」已执行成功。",
        )
        model_used = state.get("model_used") or ""
    else:
        reply_text, model_used = await _summarize_execution_result(
            template=template,
            extracted_data=extracted,
            config=config,
        )

    workflow_view = _build_workflow_view(
        template=template,
        status="COMPLETED",
        collected=collected,
        tickets={},
        current_slot=None,
        lookup_candidates=[],
        pending_confirmation=None,
        active_widget=None,
    )
    return {
        "reply_text": reply_text,
        "model_used": model_used,
        "workflow_view": workflow_view,
        "status": "COMPLETED",
    }


async def _summarize_execution_result(
    template: RuntimeTemplateSpec,
    extracted_data: Any,
    config: RunnableConfig,
) -> tuple[str, str]:
    cfg = _cfg(config)
    model_cfg: RuntimeModelConfig = cfg["primary_model"]
    timeout = float(cfg.get("llm_timeout_seconds", 90.0))
    builder: ModelBuilder = cfg.get("model_builder", build_chat_model)
    voice_reply = bool(cfg.get("voice_reply", False))

    data_preview = json.dumps(extracted_data, ensure_ascii=False)[:2500]
    prompt = template.answer_prompt or (
        f"请根据以下「{template.name}」的接口执行结果，用简洁自然的中文向用户汇报结果。"
    )
    if voice_reply:
        prompt += "\n请输出适合语音朗读的简洁语句，避免 Markdown 表格与符号。"

    try:
        model = builder(model_cfg, timeout)
        ai_msg = await model.ainvoke(
            [
                SystemMessage(content=prompt),
                HumanMessage(content=f"执行结果 JSON：\n{data_preview}"),
            ],
            config=config,
        )
        text = ai_msg.content if isinstance(ai_msg.content, str) else str(ai_msg.content)
        return text.strip() or f"「{template.name}」已执行成功。", model_cfg.model_name
    except Exception:  # noqa: BLE001
        return f"「{template.name}」已执行成功。", model_cfg.model_name


async def _finalize_cancelled_node(
    state: TemplateSubgraphState,
    config: RunnableConfig,
) -> dict[str, Any]:
    template = _find_template(config, state["template_id"])
    workflow_view = _build_workflow_view(
        template=template,
        status="CANCELLED",
        collected={},
        tickets={},
        current_slot=None,
        lookup_candidates=[],
        pending_confirmation=None,
        active_widget=None,
    )
    return {
        "reply_text": f"已取消「{template.name}」操作，临时安全数据已清理。",
        "status": "CANCELLED",
        "executed": False,
        "workflow_view": workflow_view,
    }


def compile_template_subgraph() -> Any:
    """Compile the reusable LangGraph Subgraph handling all interactive API templates."""
    builder = StateGraph(TemplateSubgraphState)
    builder.add_node("initial_extract", _initial_extract_node)
    builder.add_node("evaluate_next_step", _evaluate_next_step_node)
    builder.add_node("wait_input", _wait_user_input_node)
    builder.add_node("wait_confirm", _wait_confirm_node)
    builder.add_node("apply_resume", _apply_user_resume_node)
    builder.add_node("execute_steps", _execute_template_steps_node)
    builder.add_node("format_reply", _format_reply_node)
    builder.add_node("finalize_cancelled", _finalize_cancelled_node)

    builder.add_edge(START, "initial_extract")
    builder.add_edge("initial_extract", "evaluate_next_step")
    builder.add_conditional_edges(
        "evaluate_next_step",
        _route_after_evaluate,
        {
            "wait_input": "wait_input",
            "wait_confirm": "wait_confirm",
            "execute": "execute_steps",
            "cancel": "finalize_cancelled",
        },
    )
    builder.add_edge("wait_input", "apply_resume")
    builder.add_edge("wait_confirm", "apply_resume")
    builder.add_edge("apply_resume", "evaluate_next_step")
    builder.add_conditional_edges(
        "execute_steps",
        _route_after_execute,
        {
            "recover": "evaluate_next_step",
            "format": "format_reply",
        },
    )
    builder.add_edge("format_reply", END)
    builder.add_edge("finalize_cancelled", END)

    # Compiled without its own checkpointer so parent checkpointer manages thread interrupts cleanly.
    return builder.compile()


async def execute_readonly_template_tool(
    template: RuntimeTemplateSpec,
    user_text: str,
    extracted_slots: dict[str, Any],
    config: RunnableConfig,
) -> dict[str, Any]:
    """Execute a stateless READ template registered in TOOL mode and summarize the result."""
    cfg = _cfg(config)
    executor: JavaExecutorClient = cfg["java_executor"]

    slot_values: dict[str, Any] = {}
    slot_map = {s.slot_key: s for s in template.slots}
    for slot in _sorted_slots(template):
        if slot.default_value is not None and not slot.sensitive:
            slot_values[slot.slot_key] = slot.default_value
    for k, v in (extracted_slots or {}).items():
        slot = slot_map.get(k)
        if slot is not None and not slot.sensitive and v is not None:
            validated, err = _validate_slot_value(slot, v)
            if err is None and validated is not None:
                slot_values[k] = validated

    result = await executor.execute_template_steps(
        account_id=int(cfg["account_id"]),
        conversation_id=cfg.get("conversation_id"),
        session_uuid=str(cfg.get("session_uuid") or cfg.get("thread_id")),
        template_id=template.id,
        slot_values=slot_values,
        bearer_token=str(cfg.get("bearer_token") or ""),
        llm_model_used=cfg["primary_model"].model_name,
        trace_id=str(cfg.get("trace_id") or ""),
        dry_run=False,
    )

    success = bool(result.get("success"))
    extracted_data = result.get("extractedData")
    if not success:
        reply = f"调用「{template.name}」失败：{result.get('errorMessage') or '下游接口异常'}。"
        model_used = cfg["primary_model"].model_name
    elif (template.reply_mode or "").upper() == "DIRECT_TEMPLATE" and template.direct_reply_template:
        reply = _render_simple_template(
            template.direct_reply_template,
            slot_values,
            {},
            f"「{template.name}」查询完成。",
        )
        model_used = cfg["primary_model"].model_name
    else:
        reply, model_used = await _summarize_execution_result(
            template=template,
            extracted_data=extracted_data,
            config=config,
        )

    workflow_view = _build_workflow_view(
        template=template,
        status="COMPLETED",
        collected=slot_values,
        tickets={},
        current_slot=None,
        lookup_candidates=[],
        pending_confirmation=None,
        active_widget=None,
    )
    return {
        "reply_text": reply,
        "model_used": model_used,
        "executed": True,
        "execution_success": success,
        "execution_http_status": result.get("httpStatus"),
        "extracted_data": extracted_data,
        "audit_id": result.get("auditId"),
        "step_results": list(result.get("stepResults") or []),
        "workflow_view": workflow_view,
    }
