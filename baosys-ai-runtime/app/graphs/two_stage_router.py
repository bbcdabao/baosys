"""Two-stage intent router for scaling smoothly to 100+ visual workflows.

Stage 1 (sub-millisecond lexical + bilingual bigram + subsystem-affinity pre-filter,
with optional cached embedding cosine boost when an embedding model is configured):
  When authorized workflows exceed `threshold`, narrows 100+ workflows down to
  Top-K high-recall candidates so Stage 2 (fast LLM classifier) stays fast, accurate, and
  within a tight token budget.
"""

from __future__ import annotations

import logging
import math
import re
from collections import OrderedDict
from typing import Any

from app.schemas.chat import RuntimeModelConfig, RuntimeVisualWorkflowSpec

logger = logging.getLogger(__name__)

_ASCII_WORD_RE = re.compile(r"[a-z0-9_]+")
_CJK_SEQ_RE = re.compile(r"[\u4e00-\u9fff]+")
_EMBED_CACHE_MAX_SIZE = 512
_workflow_embed_cache: OrderedDict[tuple[int, int, str, str], list[float]] = OrderedDict()


def _cosine_similarity(a: list[float], b: list[float]) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=False))
    norm_a = math.sqrt(sum(x * x for x in a))
    norm_b = math.sqrt(sum(y * y for y in b))
    if norm_a == 0.0 or norm_b == 0.0:
        return 0.0
    return dot / (norm_a * norm_b)


def _workflow_signature(wf: RuntimeVisualWorkflowSpec) -> str:
    samples = " / ".join(s.strip() for s in wf.sample_utterances[:5] if s and s.strip())
    parts = [wf.name, wf.workflow_code, wf.description, samples]
    return " | ".join(p for p in parts if p)


def _cache_get(key: tuple[int, int, str, str]) -> list[float] | None:
    vec = _workflow_embed_cache.get(key)
    if vec is not None:
        _workflow_embed_cache.move_to_end(key)
    return vec


def _cache_put(key: tuple[int, int, str, str], vec: list[float]) -> None:
    _workflow_embed_cache[key] = vec
    _workflow_embed_cache.move_to_end(key)
    while len(_workflow_embed_cache) > _EMBED_CACHE_MAX_SIZE:
        _workflow_embed_cache.popitem(last=False)


def clear_workflow_embedding_cache() -> None:
    """Clear in-process workflow embedding cache (used in tests)."""
    _workflow_embed_cache.clear()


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


def shortlist_candidates(
    user_text: str,
    source_system_code: str,
    workflows: list[RuntimeVisualWorkflowSpec],
    *,
    threshold: int = 12,
    top_k: int = 8,
) -> tuple[list[RuntimeVisualWorkflowSpec], dict[str, Any]]:
    """Run Stage-1 candidate shortlisting when authorized workflow catalog exceeds `threshold`."""
    total = len(workflows)
    if total <= threshold:
        return (
            workflows,
            {
                "routerStage": "single_stage",
                "totalCandidates": total,
                "shortlistedCount": total,
                "shortlistThreshold": threshold,
            },
        )

    query_feats = extract_features(user_text)
    scored_items = [
        (_score_visual_workflow(user_text, query_feats, source_system_code, wf), wf)
        for wf in workflows
    ]
    scored_items.sort(key=lambda item: item[0], reverse=True)
    picked = scored_items[: max(1, top_k)]
    top_score = round(picked[0][0], 3) if picked else 0.0

    return (
        [item[1] for item in picked],
        {
            "routerStage": "two_stage",
            "totalCandidates": total,
            "shortlistedCount": len(picked),
            "shortlistThreshold": threshold,
            "topScore": top_score,
        },
    )


async def shortlist_candidates_async(
    user_text: str,
    source_system_code: str,
    workflows: list[RuntimeVisualWorkflowSpec],
    *,
    threshold: int = 12,
    top_k: int = 8,
    embedding_model: RuntimeModelConfig | None = None,
    embedding_client: Any | None = None,
) -> tuple[list[RuntimeVisualWorkflowSpec], dict[str, Any]]:
    """Stage-1 candidate shortlisting with optional cached embedding semantic boost.

    Falls back seamlessly to pure lexical scoring if no embedding model is configured
    or if embedding inference raises an error.
    """
    total = len(workflows)
    if total <= threshold:
        return (
            workflows,
            {
                "routerStage": "single_stage",
                "totalCandidates": total,
                "shortlistedCount": total,
                "shortlistThreshold": threshold,
                "semanticBoost": False,
            },
        )

    query_feats = extract_features(user_text)
    lexical_scores: dict[int, float] = {
        wf.id: _score_visual_workflow(user_text, query_feats, source_system_code, wf)
        for wf in workflows
    }

    semantic_scores: dict[int, float] = {}
    semantic_used = False
    if embedding_model is not None and embedding_client is not None and user_text.strip():
        try:
            missing_wfs: list[tuple[tuple[int, int, str, str], RuntimeVisualWorkflowSpec]] = []
            cached_vecs: dict[int, list[float]] = {}
            for wf in workflows:
                key = (wf.id, wf.version, embedding_model.provider_code, embedding_model.model_name)
                cached = _cache_get(key)
                if cached is not None:
                    cached_vecs[wf.id] = cached
                else:
                    missing_wfs.append((key, wf))

            texts_to_embed = [user_text.strip()] + [_workflow_signature(wf) for _, wf in missing_wfs]
            vectors = await embedding_client.embed_texts(texts_to_embed, embedding_model)
            if vectors and vectors[0]:
                query_vec = vectors[0]
                for idx, (key, wf) in enumerate(missing_wfs, start=1):
                    if idx < len(vectors) and vectors[idx]:
                        _cache_put(key, vectors[idx])
                        cached_vecs[wf.id] = vectors[idx]
                for wf in workflows:
                    wf_vec = cached_vecs.get(wf.id)
                    if wf_vec:
                        sim = _cosine_similarity(query_vec, wf_vec)
                        if sim > 0.0:
                            semantic_scores[wf.id] = sim * 6.0
                semantic_used = bool(semantic_scores)
        except Exception as exc:  # noqa: BLE001
            logger.warning(
                "Stage-1 semantic shortlisting failed; falling back to lexical: %s",
                type(exc).__name__,
            )

    scored_items = [
        (lexical_scores[wf.id] + semantic_scores.get(wf.id, 0.0), wf)
        for wf in workflows
    ]
    scored_items.sort(key=lambda item: item[0], reverse=True)
    picked = scored_items[: max(1, top_k)]
    top_score = round(picked[0][0], 3) if picked else 0.0

    return (
        [item[1] for item in picked],
        {
            "routerStage": "two_stage_semantic" if semantic_used else "two_stage",
            "totalCandidates": total,
            "shortlistedCount": len(picked),
            "shortlistThreshold": threshold,
            "semanticBoost": semantic_used,
            "topScore": top_score,
        },
    )
