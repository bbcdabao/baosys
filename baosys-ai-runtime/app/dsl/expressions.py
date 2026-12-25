"""Safe template placeholder renderer and condition expression evaluator (strictly zero eval/exec)."""

from __future__ import annotations

import json
import re
from typing import Any

_EXACT_PLACEHOLDER_RE = re.compile(r"^\{\{\s*([A-Za-z][A-Za-z0-9_.\-]*)\s*\}\}$")
_INLINE_PLACEHOLDER_RE = re.compile(r"\{\{\s*([A-Za-z][A-Za-z0-9_.\-]*)\s*\}\}")
_COMPARISON_RE = re.compile(
    r"^\s*(.+?)\s+(==|!=|>=|<=|>|<|contains|not_contains|is_empty|is_not_empty)\s*(.*?)\s*$",
    re.IGNORECASE,
)


def resolve_path(path: str, context: dict[str, Any]) -> Any:
    """Resolve a dotted variable path such as `n_extract.username` from node output context."""
    parts = [p.strip() for p in path.split(".") if p.strip()]
    current: Any = context
    for part in parts:
        if isinstance(current, dict):
            if part in current:
                current = current[part]
            else:
                return None
        elif isinstance(current, list):
            try:
                idx = int(part)
                current = current[idx] if 0 <= idx < len(current) else None
            except ValueError:
                return None
        else:
            return None
    return current


def render_value(template: Any, context: dict[str, Any]) -> Any:
    """Recursively render `{{node.field}}` placeholders in strings, dicts, and lists."""
    if isinstance(template, str):
        exact = _EXACT_PLACEHOLDER_RE.match(template.strip())
        if exact:
            return resolve_path(exact.group(1), context)

        def _replace(match: re.Match[str]) -> str:
            val = resolve_path(match.group(1), context)
            if val is None:
                return ""
            if isinstance(val, (dict, list)):
                return json.dumps(val, ensure_ascii=False)
            if isinstance(val, bool):
                return "true" if val else "false"
            return str(val)

        return _INLINE_PLACEHOLDER_RE.sub(_replace, template)

    if isinstance(template, dict):
        return {str(k): render_value(v, context) for k, v in template.items()}

    if isinstance(template, list):
        return [render_value(item, context) for item in template]

    return template


def mask_sensitive_preview(data: Any) -> Any:
    """Mask vault tickets and sensitive keys before recording node traces."""
    if isinstance(data, str):
        if data.startswith("vault://tk_"):
            return "******（安全票据）"
        return data if len(data) <= 500 else data[:500] + "..."
    if isinstance(data, dict):
        out: dict[str, Any] = {}
        for k, v in data.items():
            key_lower = str(k).lower()
            if any(tok in key_lower for tok in ("password", "secret", "apikey", "token", "ticket")):
                out[str(k)] = "******"
            else:
                out[str(k)] = mask_sensitive_preview(v)
        return out
    if isinstance(data, list):
        return [mask_sensitive_preview(x) for x in data[:20]]
    return data


def evaluate_condition(expr: str | None, context: dict[str, Any]) -> bool:
    """Safely evaluate boolean condition expressions supporting AND / OR and fixed operators."""
    if not expr or not expr.strip():
        return True

    or_groups = re.split(r"\s+OR\s+|\s*\|\|\s*", expr.strip(), flags=re.IGNORECASE)
    for or_part in or_groups:
        and_clauses = re.split(r"\s+AND\s+|\s*&&\s*", or_part.strip(), flags=re.IGNORECASE)
        if all(_eval_single_clause(clause, context) for clause in and_clauses):
            return True
    return False


def _eval_single_clause(clause: str, context: dict[str, Any]) -> bool:
    cleaned = clause.strip()
    if not cleaned:
        return True
    match = _COMPARISON_RE.match(cleaned)
    if not match:
        exact = _EXACT_PLACEHOLDER_RE.match(cleaned)
        if exact:
            return _is_truthy(resolve_path(exact.group(1), context))
        low = cleaned.lower()
        if low == "true":
            return True
        if low == "false":
            return False
        # Reject arbitrary unparsed strings / invalid expressions rather than treating them truthy.
        return False

    left_raw, op, right_raw = match.group(1), match.group(2).lower(), match.group(3)
    left = _eval_operand(left_raw, context)

    if op == "is_empty":
        return left is None or left == "" or left == [] or left == {}
    if op == "is_not_empty":
        return not (left is None or left == "" or left == [] or left == {})

    right = _eval_operand(right_raw, context)
    if op == "==":
        return _equals(left, right)
    if op == "!=":
        return not _equals(left, right)
    if op == "contains":
        if isinstance(left, list):
            return right in left
        return str(right or "") in str(left or "")
    if op == "not_contains":
        if isinstance(left, list):
            return right not in left
        return str(right or "") not in str(left or "")

    left_num = _to_float(left)
    right_num = _to_float(right)
    if left_num is None or right_num is None:
        return False
    if op == ">":
        return left_num > right_num
    if op == ">=":
        return left_num >= right_num
    if op == "<":
        return left_num < right_num
    if op == "<=":
        return left_num <= right_num
    return False


def _eval_operand(token: str, context: dict[str, Any]) -> Any:
    raw = token.strip()
    exact = _EXACT_PLACEHOLDER_RE.match(raw)
    if exact:
        return resolve_path(exact.group(1), context)
    if (raw.startswith('"') and raw.endswith('"')) or (raw.startswith("'") and raw.endswith("'")):
        return raw[1:-1]
    low = raw.lower()
    if low == "true":
        return True
    if low == "false":
        return False
    if low in ("null", "none"):
        return None
    num = _to_float(raw)
    if num is not None:
        return int(num) if num.is_integer() and "." not in raw else num
    return raw


def _equals(left: Any, right: Any) -> bool:
    if isinstance(left, bool) or isinstance(right, bool):
        return _is_truthy(left) == _is_truthy(right)
    ln = _to_float(left)
    rn = _to_float(right)
    if ln is not None and rn is not None:
        return ln == rn
    return str(left) == str(right)


def _is_truthy(val: Any) -> bool:
    if isinstance(val, bool):
        return val
    if val is None:
        return False
    if isinstance(val, (int, float)):
        return val != 0
    if isinstance(val, str):
        return val.strip().lower() not in ("", "false", "0", "no", "null", "none")
    return bool(val)


def _to_float(val: Any) -> float | None:
    if isinstance(val, bool) or val is None:
        return None
    try:
        return float(val)
    except (TypeError, ValueError):
        return None
