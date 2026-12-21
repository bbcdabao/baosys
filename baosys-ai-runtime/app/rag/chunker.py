"""Heading-aware recursive text chunker for enterprise RAG indexing."""

from __future__ import annotations

import math
import re
from dataclasses import dataclass

_HEADING_RE = re.compile(r"^(#{1,6})\s+(.+)$")


@dataclass(slots=True)
class ChunkItem:
    """Single document chunk ready for embedding and persistence."""

    chunk_index: int
    section_title: str | None
    content: str
    token_estimate: int


def split_text_chunks(
    text: str,
    *,
    chunk_size: int = 600,
    chunk_overlap: int = 100,
) -> list[ChunkItem]:
    """Split text along Markdown heading boundaries and natural sentence breaks."""
    if not text or not text.strip():
        return []

    safe_size = max(100, min(int(chunk_size), 4000))
    safe_overlap = max(0, min(int(chunk_overlap), safe_size // 2))

    sections: list[tuple[str | None, str]] = []
    current_heading: str | None = None
    buffer: list[str] = []

    for line in text.replace("\r\n", "\n").split("\n"):
        match = _HEADING_RE.match(line.strip())
        if match:
            body = "\n".join(buffer).strip()
            if body:
                sections.append((current_heading, body))
            buffer = []
            current_heading = match.group(2).strip()[:240]
        else:
            buffer.append(line)

    tail = "\n".join(buffer).strip()
    if tail:
        sections.append((current_heading, tail))

    items: list[ChunkItem] = []
    idx = 0
    for heading, body in sections:
        if len(body) <= safe_size:
            items.append(
                ChunkItem(
                    chunk_index=idx,
                    section_title=heading,
                    content=body,
                    token_estimate=_estimate_tokens(body),
                )
            )
            idx += 1
            continue

        pos = 0
        body_len = len(body)
        while pos < body_len:
            end = min(body_len, pos + safe_size)
            if end < body_len:
                natural = _find_natural_break(body, pos, end)
                if natural > pos + safe_size // 2:
                    end = natural
            piece = body[pos:end].strip()
            if piece:
                items.append(
                    ChunkItem(
                        chunk_index=idx,
                        section_title=heading,
                        content=piece,
                        token_estimate=_estimate_tokens(piece),
                    )
                )
                idx += 1
            if end >= body_len:
                break
            pos = max(pos + 1, end - safe_overlap)

    return items


def _find_natural_break(text: str, start: int, end: int) -> int:
    para = text.rfind("\n\n", start, end)
    if para > start:
        return para
    for i in range(end - 1, start, -1):
        if text[i] in ("。", "！", "？", "\n", "."):
            return i + 1
    return end


def _estimate_tokens(text: str) -> int:
    return max(1, math.ceil(len(text) / 2))
