"""Multi-format document parser supporting Markdown, TXT, HTML, JSON, CSV, PDF, and DOCX."""

from __future__ import annotations

import base64
import io
import re
from pathlib import Path

_HTML_TAG_RE = re.compile(r"<[^>]+>")
_MULTI_SPACE_RE = re.compile(r"[ \t]+")


def parse_document_text(
    *,
    file_name: str,
    mime_type: str = "",
    raw_text: str | None = None,
    file_content_base64: str | None = None,
) -> str:
    """Extract normalized plain/markdown text from uploaded file bytes or raw text."""
    ext = Path(file_name or "").suffix.lower()
    if raw_text and raw_text.strip() and ext not in (".pdf", ".docx"):
        return _clean_text(raw_text, is_html=ext in (".html", ".htm"))

    if not file_content_base64:
        return _clean_text(raw_text or "", is_html=ext in (".html", ".htm"))

    raw_bytes = base64.b64decode(file_content_base64)
    if ext == ".pdf" or "pdf" in (mime_type or "").lower():
        return _parse_pdf(raw_bytes)
    if ext == ".docx" or "wordprocessingml" in (mime_type or "").lower():
        return _parse_docx(raw_bytes)

    decoded = raw_bytes.decode("utf-8", errors="replace")
    return _clean_text(decoded, is_html=ext in (".html", ".htm"))


def _parse_pdf(data: bytes) -> str:
    from pypdf import PdfReader

    reader = PdfReader(io.BytesIO(data))
    pages: list[str] = []
    for idx, page in enumerate(reader.pages, start=1):
        text = (page.extract_text() or "").strip()
        if text:
            pages.append(f"## 第 {idx} 页\n{text}")
    return "\n\n".join(pages).strip()


def _parse_docx(data: bytes) -> str:
    from docx import Document

    doc = Document(io.BytesIO(data))
    blocks: list[str] = []
    for para in doc.paragraphs:
        text = para.text.strip()
        if not text:
            continue
        style_name = (para.style.name if para.style else "") or ""
        if style_name.lower().startswith("heading"):
            blocks.append(f"## {text}")
        else:
            blocks.append(text)
    for table in doc.tables:
        for row in table.rows:
            cells = [c.text.strip().replace("\n", " ") for c in row.cells]
            if any(cells):
                blocks.append(" | ".join(cells))
    return "\n\n".join(blocks).strip()


def _clean_text(text: str, *, is_html: bool) -> str:
    normalized = text.replace("\r\n", "\n").replace("\r", "\n")
    if is_html:
        normalized = _HTML_TAG_RE.sub(" ", normalized)
    lines = [_MULTI_SPACE_RE.sub(" ", line).rstrip() for line in normalized.split("\n")]
    return "\n".join(lines).strip()
