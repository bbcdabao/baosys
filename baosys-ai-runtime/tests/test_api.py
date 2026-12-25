"""API contract tests for internal auth, SSE token streaming, sync turns, and thread deletion."""

from __future__ import annotations

import json

import pytest
from httpx import ASGITransport, AsyncClient

from app.core.config import RuntimeSettings
from app.main import create_app
from tests.test_main_graph import StubStreamingChatModel


def _sample_payload(thread_id: str = "sess-sse-1", message: str = "帮我总结一下") -> dict:
    return {
        "sessionUuid": thread_id,
        "threadId": thread_id,
        "accountId": 101,
        "sourceSystemCode": "MGR",
        "message": message,
        "inputMode": "TEXT",
        "permissions": ["AI:chat:use"],
        "pageContext": {"module": "users"},
        "voiceReply": False,
        "primaryModel": {
            "id": 1,
            "providerCode": "qwen",
            "protocol": "OPENAI_COMPATIBLE",
            "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
            "modelName": "qwen-plus",
            "apiKey": "sk-test-secret",
        },
    }


def _parse_sse(raw: str) -> list[tuple[str, dict]]:
    events: list[tuple[str, dict]] = []
    event_name = ""
    data_lines: list[str] = []
    for line in raw.splitlines():
        if line.startswith("event:"):
            event_name = line.split(":", 1)[1].strip()
        elif line.startswith("data:"):
            data_lines.append(line.split(":", 1)[1].strip())
        elif line == "" and event_name:
            events.append((event_name, json.loads("\n".join(data_lines))))
            event_name = ""
            data_lines = []
    return events


@pytest.mark.asyncio
async def test_health_and_internal_token_enforcement() -> None:
    settings = RuntimeSettings(
        internal_token="secret-internal-token",
        checkpointer_backend="memory",
    )
    app = create_app(
        settings=settings,
        model_builder=lambda cfg, timeout: StubStreamingChatModel(),
    )

    async with app.router.lifespan_context(app):
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            health_resp = await client.get("/health")
            assert health_resp.status_code == 200
            assert health_resp.json()["checkpointerBackend"] == "memory"

            unauth = await client.post("/runtime/v1/chat/turn", json=_sample_payload())
            assert unauth.status_code == 401

            wrong = await client.post(
                "/runtime/v1/chat/turn",
                json=_sample_payload(),
                headers={"X-Internal-Token": "wrong"},
            )
            assert wrong.status_code == 401


@pytest.mark.asyncio
async def test_sse_stream_emits_live_deltas_node_events_and_done() -> None:
    settings = RuntimeSettings(
        internal_token="secret-internal-token",
        checkpointer_backend="memory",
    )
    app = create_app(
        settings=settings,
        model_builder=lambda cfg, timeout: StubStreamingChatModel(),
    )

    async with app.router.lifespan_context(app):
        transport = ASGITransport(app=app)
        async with AsyncClient(transport=transport, base_url="http://test") as client:
            headers = {
                "X-Internal-Token": "secret-internal-token",
                "X-Trace-Id": "trace-abc-999",
            }
            resp = await client.post(
                "/runtime/v1/chat/stream",
                json=_sample_payload(thread_id="sess-stream-1"),
                headers=headers,
            )
            assert resp.status_code == 200
            assert resp.headers["x-trace-id"] == "trace-abc-999"

            events = _parse_sse(resp.text)
            names = [name for name, _ in events]
            assert "status" in names
            assert "node_event" in names
            assert "delta" in names
            assert names[-1] == "done"

            deltas = [data["text"] for name, data in events if name == "delta"]
            assert "".join(deltas) == "你好，这是流式回复。(turn=1)"

            done_data = events[-1][1]
            assert done_data["replyText"] == "你好，这是流式回复。(turn=1)"
            assert done_data["llmModelUsed"] == "qwen-plus"
            assert done_data["route"] == "direct_chat"

            # Verify thread cleanup resets checkpointer memory
            del_resp = await client.delete("/runtime/v1/threads/sess-stream-1", headers=headers)
            assert del_resp.status_code == 204

            after_del = await client.post(
                "/runtime/v1/chat/turn",
                json=_sample_payload(thread_id="sess-stream-1", message="重置后再问"),
                headers=headers,
            )
            assert after_del.status_code == 200
            assert "turn=1" in after_del.json()["replyText"]


@pytest.mark.asyncio
async def test_http_java_executor_client_reuses_pool_and_closes_cleanly() -> None:
    from app.clients.java_executor import HttpJavaExecutorClient

    client = HttpJavaExecutorClient(base_url="http://127.0.0.1:9092/baosys-ai", internal_token="tok")
    c1 = client._get_client()
    c2 = client._get_client()
    assert c1 is c2
    assert not c1.is_closed

    await client.aclose()
    assert c1.is_closed
    assert client._client is None
