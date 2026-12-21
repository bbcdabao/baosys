"""Phase 5 two-stage intent router for scaling smoothly to 100+ workflows and templates.

Stage 1 (sub-millisecond lexical + bilingual bigram + subsystem-affinity pre-filter):
  When authorized candidates exceed `threshold`, narrows 100+ workflows/templates down to
  Top-K high-recall candidates so Stage 2 (fast LLM classifier) stays fast, accurate, and
  within a tight token budget.
"""

from __future__ import annotations

import re
from typing import Any

from app.schemas.chat import RuntimeTemplateSpec, RuntimeVisualWorkflowSpec

_ASCII_WORD_RE = re.compile(r"[a-z0-9_]+")
_CJK_SEQ_RE = re.compile(r"[\u4e00-\u9fff]+")


def extract_features(text: str) -> set[str]:
    """Extract lowercase ASCII tokens and CJK unigrams/bigrams for bilingual matching."""
    cleaned = (text or "").strip().lower()
    if not cleaned:
        return set()
    feats: set[str] = set()
    for word in _ASCII_WORD_RE.findall(cleaned):
        if len(word) >= 2:
            feats.add(word)
    for seq in _CJK_SEQ_RE.findall(cleaned):
        for ch in seq:
            feats.add(ch)
        for i in range(len(seq) - 1):
            feats.add(seq[i : i + 2])
    return feats


def _overlap_score(query_feats: set[str], target_text: str) -> float:
    if not query_feats or not target_text:
        return 0.0
    target_feats = extract_features(target_text)
    if not target_feats:
        return 0.0
    inter = query_feats & target_feats
    if not inter:
        return 0.0
    # Weight bigrams & multi-char tokens higher than single CJK chars.
    weighted_hits = sum(2.0 if len(tok) >= 2 else 0.6 for tok in inter)
    norm = max(len(query_feats), 1)
    return weighted_hits / norm


def _score_visual_workflow(
    user_text: str,
    query_feats: set[str],
    source_system_code: str,
    wf: RuntimeVisualWorkflowSpec,
) -> float:
    lowered_q = user_text.lower()
    score = 0.0
    for sample in wf.sample_utterances:
        s = (sample or "").strip().lower()
        if not s:
            continue
        if s == lowered_q:
            score += 10.0
        elif s in lowered_q or lowered_q in s:
            score += 5.0
        else:
            score += 3.5 * _overlap_score(query_feats, s)

    score += 3.5 * _overlap_score(query_feats, f"{wf.name} {wf.workflow_code}")
    score += 2.5 * _overlap_score(query_feats, wf.description)

    if source_system_code and wf.target_system_code:
        if source_system_code.upper() == wf.target_system_code.upper():
            score += 1.2
    return score


def _score_template(
    user_text: str,
    query_feats: set[str],
    source_system_code: str,
    tpl: RuntimeTemplateSpec,
) -> float:
    lowered_q = user_text.lower()
    score = 0.0
    for sample in tpl.sample_utterances:
        s = (sample or "").strip().lower()
        if not s:
            continue
        if s == lowered_q:
            score += 10.0
        elif s in lowered_q or lowered_q in s:
            score += 5.0
        else:
            score += 3.5 * _overlap_score(query_feats, s)

    score += 3.5 * _overlap_score(query_feats, f"{tpl.name} {tpl.template_code}")
    score += 2.5 * _overlap_score(query_feats, tpl.intent_description)

    if source_system_code and tpl.target_system_code:
        if source_system_code.upper() == tpl.target_system_code.upper():
            score += 1.2
    return score


def shortlist_candidates(
    user_text: str,
    source_system_code: str,
    workflows: list[RuntimeVisualWorkflowSpec],
    templates: list[RuntimeTemplateSpec],
    *,
    threshold: int = 12,
    top_k: int = 8,
) -> tuple[list[RuntimeVisualWorkflowSpec], list[RuntimeTemplateSpec], dict[str, Any]]:
    """Run Stage-1 candidate shortlisting when authorized catalog exceeds `threshold`."""
    total = len(workflows) + len(templates)
    if total <= threshold:
        return (
            workflows,
            templates,
            {
                "routerStage": "single_stage",
                "totalCandidates": total,
                "shortlistedCount": total,
                "shortlistThreshold": threshold,
            },
        )

    query_feats = extract_features(user_text)
    scored_items: list[tuple[float, str, Any]] = []
    for wf in workflows:
        scored_items.append(
            (_score_visual_workflow(user_text, query_feats, source_system_code, wf), "wf", wf)
        )
    for tpl in templates:
        scored_items.append(
            (_score_template(user_text, query_feats, source_system_code, tpl), "tpl", tpl)
        )

    scored_items.sort(key=lambda item: item[0], reverse=True)
    picked = scored_items[: max(1, top_k)]
    top_score = round(picked[0][0], 3) if picked else 0.0

    shortlisted_wfs = [item[2] for item in picked if item[1] == "wf"]
    shortlisted_tpls = [item[2] for item in picked if item[1] == "tpl"]

    return (
        shortlisted_wfs,
        shortlisted_tpls,
        {
            "routerStage": "two_stage",
            "totalCandidates": total,
            "shortlistedCount": len(picked),
            "shortlistThreshold": threshold,
            "topScore": top_score,
        },
    )
