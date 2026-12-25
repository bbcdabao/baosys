"""Async HTTP client calling Java control-plane controlled executor endpoints.

Security invariant:
- Every request carries X-Internal-Token and X-Trace-Id.
- End-user Bearer JWT is forwarded via X-User-Authorization only in-memory and never logged.
"""

from __future__ import annotations

import logging
from typing import Any, Protocol

import httpx

logger = logging.getLogger(__name__)


class JavaExecutorClient(Protocol):
    """Protocol abstracting Java control-plane callbacks for testability."""

    async def execute_template_steps(
        self,
        *,
        account_id: int,
        conversation_id: int | None,
        session_uuid: str,
        template_id: int,
        slot_values: dict[str, Any],
        bearer_token: str,
        llm_model_used: str | None,
        trace_id: str,
        dry_run: bool = False,
    ) -> dict[str, Any]: ...

    async def load_widget_fields(
        self,
        *,
        template_id: int,
        slot_keys: list[str],
        current_values: dict[str, Any],
        bearer_token: str,
        trace_id: str,
    ) -> list[dict[str, Any]]: ...

    async def execute_lookup(
        self,
        *,
        account_id: int,
        conversation_id: int | None,
        template_id: int,
        slot_key: str,
        keyword: str,
        bearer_token: str,
        trace_id: str,
    ) -> list[dict[str, Any]]: ...

    async def execute_http(
        self,
        *,
        account_id: int,
        conversation_id: int | None,
        session_uuid: str,
        target_service_code: str,
        action_code: str,
        http_method: str,
        path_template: str,
        query_template: dict[str, str],
        headers_template: dict[str, str],
        body_template: str | None,
        slot_values: dict[str, Any],
        sensitive_keys: list[str],
        response_extract_path: str | None,
        bearer_token: str,
        llm_model_used: str | None,
        trace_id: str,
        consume_tickets: bool = True,
    ) -> dict[str, Any]: ...


class HttpJavaExecutorClient:
    """Real httpx-based callback client targeting baosys-ai-service /internal/v1/executor/*."""

    def __init__(
        self,
        base_url: str,
        internal_token: str,
        timeout_seconds: float = 45.0,
    ) -> None:
        self._base_url = base_url.strip().rstrip("/")
        self._internal_token = internal_token.strip()
        self._timeout = timeout_seconds
        self._client: httpx.AsyncClient | None = None

    def _get_client(self) -> httpx.AsyncClient:
        if self._client is None or self._client.is_closed:
            self._client = httpx.AsyncClient(
                timeout=self._timeout,
                limits=httpx.Limits(max_connections=40, max_keepalive_connections=20),
            )
        return self._client

    async def aclose(self) -> None:
        """Close the shared HTTP connection pool gracefully."""
        if self._client is not None and not self._client.is_closed:
            await self._client.aclose()
        self._client = None

    def _headers(self, bearer_token: str, trace_id: str) -> dict[str, str]:
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json",
            "X-Trace-Id": trace_id,
        }
        if self._internal_token:
            headers["X-Internal-Token"] = self._internal_token
        if bearer_token:
            headers["X-User-Authorization"] = f"Bearer {bearer_token}"
        return headers

    async def execute_template_steps(
        self,
        *,
        account_id: int,
        conversation_id: int | None,
        session_uuid: str,
        template_id: int,
        slot_values: dict[str, Any],
        bearer_token: str,
        llm_model_used: str | None,
        trace_id: str,
        dry_run: bool = False,
    ) -> dict[str, Any]:
        payload = {
            "accountId": account_id,
            "conversationId": conversation_id,
            "sessionUuid": session_uuid,
            "templateId": template_id,
            "slotValues": slot_values,
            "llmModelUsed": llm_model_used,
            "dryRun": dry_run,
        }
        return await self._post_json(
            "/internal/v1/executor/template-steps",
            payload,
            bearer_token,
            trace_id,
        )

    async def load_widget_fields(
        self,
        *,
        template_id: int,
        slot_keys: list[str],
        current_values: dict[str, Any],
        bearer_token: str,
        trace_id: str,
    ) -> list[dict[str, Any]]:
        payload = {
            "templateId": template_id,
            "slotKeys": slot_keys,
            "currentValues": current_values,
        }
        data = await self._post_json(
            "/internal/v1/executor/widget-options",
            payload,
            bearer_token,
            trace_id,
        )
        return data if isinstance(data, list) else []

    async def execute_lookup(
        self,
        *,
        account_id: int,
        conversation_id: int | None,
        template_id: int,
        slot_key: str,
        keyword: str,
        bearer_token: str,
        trace_id: str,
    ) -> list[dict[str, Any]]:
        payload = {
            "accountId": account_id,
            "conversationId": conversation_id,
            "templateId": template_id,
            "slotKey": slot_key,
            "keyword": keyword,
        }
        data = await self._post_json(
            "/internal/v1/executor/lookup-candidates",
            payload,
            bearer_token,
            trace_id,
        )
        return data if isinstance(data, list) else []

    async def execute_http(
        self,
        *,
        account_id: int,
        conversation_id: int | None,
        session_uuid: str,
        target_service_code: str,
        action_code: str,
        http_method: str,
        path_template: str,
        query_template: dict[str, str],
        headers_template: dict[str, str],
        body_template: str | None,
        slot_values: dict[str, Any],
        sensitive_keys: list[str],
        response_extract_path: str | None,
        bearer_token: str,
        llm_model_used: str | None,
        trace_id: str,
        consume_tickets: bool = True,
    ) -> dict[str, Any]:
        payload = {
            "accountId": account_id,
            "conversationId": conversation_id,
            "sessionUuid": session_uuid,
            "targetServiceCode": target_service_code,
            "actionCode": action_code,
            "httpMethod": http_method,
            "pathTemplate": path_template,
            "queryTemplate": query_template,
            "headersTemplate": headers_template,
            "bodyTemplate": body_template,
            "slotValues": slot_values,
            "sensitiveKeys": sensitive_keys,
            "responseExtractPath": response_extract_path,
            "llmModelUsed": llm_model_used,
            "consumeTickets": consume_tickets,
        }
        data = await self._post_json(
            "/internal/v1/executor/http",
            payload,
            bearer_token,
            trace_id,
        )
        return data if isinstance(data, dict) else {"success": False, "errorMessage": "Invalid response"}

    async def _post_json(
        self,
        path: str,
        payload: dict[str, Any],
        bearer_token: str,
        trace_id: str,
    ) -> Any:
        url = f"{self._base_url}{path}"
        client = self._get_client()
        response = await client.post(
            url,
            json=payload,
            headers=self._headers(bearer_token, trace_id),
        )
        if response.status_code >= 400:
            logger.warning(
                "Java executor callback failed path=%s status=%s trace_id=%s",
                path,
                response.status_code,
                trace_id,
            )
            raise RuntimeError(f"Java executor callback returned HTTP {response.status_code}")
        body = response.json()
        if isinstance(body, dict) and "data" in body:
            return body["data"]
        return body
