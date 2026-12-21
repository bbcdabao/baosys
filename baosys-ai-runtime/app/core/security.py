"""Internal service authentication and trace propagation helpers."""

from __future__ import annotations

import hmac
import logging
import uuid

from fastapi import Header, HTTPException, Request, status

from app.core.config import RuntimeSettings

logger = logging.getLogger(__name__)


async def verify_internal_request(
    request: Request,
    x_internal_token: str | None = Header(default=None, alias="X-Internal-Token"),
    x_trace_id: str | None = Header(default=None, alias="X-Trace-Id"),
) -> str:
    """Validate internal shared token and return normalized trace id."""
    settings: RuntimeSettings = request.app.state.settings
    expected = settings.internal_token.strip()

    if expected:
        provided = (x_internal_token or "").strip()
        if not provided or not hmac.compare_digest(provided, expected):
            logger.warning("Rejected unauthorized internal runtime call path=%s", request.url.path)
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or missing X-Internal-Token",
            )
    elif not settings.allow_insecure_dev:
        logger.error("AI_RUNTIME_INTERNAL_TOKEN is not configured and insecure dev mode is disabled")
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Runtime internal authentication token is not configured",
        )

    trace_id = (x_trace_id or "").strip() or uuid.uuid4().hex
    request.state.trace_id = trace_id
    return trace_id
