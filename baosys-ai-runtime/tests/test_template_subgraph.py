"""End-to-end LangGraph Phase 2 tests covering Tool mode, interactive Subgraph interrupts,
vault ticket passthrough, EDIT_SLOT rollback, HTTP 409 single-slot recovery, and zero-secret checks."""

from __future__ import annotations

import json
from typing import Any

import pytest
from httpx import ASGITransport, AsyncClient
from langchain_core.callbacks import AsyncCallbackManagerForLLMRun, CallbackManagerForLLMRun
from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import AIMessage, BaseMessage
from langchain_core.outputs import ChatGeneration, ChatResult

from app.core.config import RuntimeSettings
from app.main import create_app


class ScriptedChatModel(BaseChatModel):
    """Deterministic scripted LLM returning queued JSON/text replies."""

    replies: list[str]

    @property
    def _llm_type(self) -> str:
        return "scripted-test"

    def _generate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: CallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        _ = messages, stop, run_manager, kwargs
        text = self.replies.pop(0) if self.replies else "{}"
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])

    async def _agenerate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: AsyncCallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        return self._generate(messages, stop=stop, **kwargs)


class FakeJavaExecutor:
    """In-memory stub simulating Java /internal/v1/executor/* controlled callbacks."""

    def __init__(self) -> None:
        self.executions: list[dict[str, Any]] = []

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
        self.executions.append(
            {
                "template_id": template_id,
                "slot_values": dict(slot_values),
                "bearer_token": bearer_token,
            }
        )
        if template_id == 1:
            return {
                "success": True,
                "httpStatus": 200,
                "extractedData": [{"id": 1, "name": "admin"}, {"id": 2, "name": "demo_ops"}],
                "auditId": 701,
                "stepResults": [],
            }
        # Simulate HTTP 409 duplicate username -> single-slot rollback preserving vault ticket!
        if slot_values.get("username") == "dup_ops":
            return {
                "success": False,
                "httpStatus": 409,
                "bizCode": "USER_409_001",
                "errorMessage": "账户名已存在",
                "auditId": 702,
                "stepResults": [],
            }
        return {
            "success": True,
            "httpStatus": 200,
            "extractedData": {"id": 88, "name": slot_values.get("username")},
            "auditId": 703,
            "stepResults": [],
        }

    async def load_widget_fields(
        self,
        *,
        template_id: int,
        slot_keys: list[str],
        current_values: dict[str, Any],
        bearer_token: str,
        trace_id: str,
    ) -> list[dict[str, Any]]:
        _ = template_id, current_values, bearer_token, trace_id
        return [
            {
                "slotKey": key,
                "label": "初始密码" if key == "password" else "账户名",
                "valueType": "PASSWORD" if key == "password" else "STRING",
                "widgetType": "PASSWORD" if key == "password" else "TEXT",
                "required": True,
                "sensitive": key == "password",
                "options": [],
                "validation": {},
                "allowCustomInput": False,
                "includeParentValue": False,
            }
            for key in slot_keys
        ]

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
        _ = account_id, conversation_id, template_id, slot_key, keyword, bearer_token, trace_id
        return []


def _templates_catalog() -> list[dict[str, Any]]:
    return [
        {
            "id": 1,
            "templateCode": "mgr_list_users",
            "name": "查看用户列表",
            "targetSystemCode": "MGR",
            "intentDescription": "查询系统用户列表",
            "sampleUtterances": ["看看系统里有哪些用户"],
            "collectionStrategy": "ONE_BY_ONE",
            "riskLevel": "READ",
            "confirmRequired": False,
            "replyMode": "LLM_SUMMARY",
            "exposureMode": "TOOL",
            "stepNames": [],
            "slots": [],
            "errorRecoveryRules": [],
        },
        {
            "id": 10,
            "templateCode": "mgr_create_user",
            "name": "创建系统账户",
            "targetSystemCode": "MGR",
            "intentDescription": "新建一个系统登录账号",
            "sampleUtterances": ["帮我建个账号"],
            "collectionStrategy": "ONE_BY_ONE",
            "riskLevel": "WRITE",
            "confirmRequired": True,
            "confirmPromptTemplate": "即将创建账户 {{username}}，确认执行吗？",
            "replyMode": "DIRECT_TEMPLATE",
            "directReplyTemplate": "账户 {{username}} 已创建成功！",
            "exposureMode": "SUBGRAPH",
            "stepNames": ["创建账户"],
            "slots": [
                {
                    "slotKey": "username",
                    "label": "账户登录名",
                    "valueType": "STRING",
                    "required": True,
                    "askOrder": 10,
                    "sensitive": False,
                    "hasLookup": False,
                    "canGroupInMiniForm": True,
                },
                {
                    "slotKey": "password",
                    "label": "初始密码",
                    "valueType": "PASSWORD",
                    "required": True,
                    "askOrder": 20,
                    "sensitive": True,
                    "hasLookup": False,
                    "canGroupInMiniForm": True,
                },
            ],
            "errorRecoveryRules": [
                {
                    "httpStatus": 409,
                    "bizCode": "USER_409_001",
                    "targetSlotKey": "username",
                    "retryPrompt": "该账户名已存在，请换一个新的账户登录名。",
                }
            ],
        },
    ]


def _base_model() -> dict[str, Any]:
    return {
        "id": 1,
        "providerCode": "qwen",
        "protocol": "OPENAI_COMPATIBLE",
        "baseUrl": "https://dashscope.aliyuncs.com/compatible-mode/v1",
        "modelName": "qwen-plus",
        "apiKey": "sk-never-persist-in-checkpoint",
    }


@pytest.mark.asyncio
async def test_readonly_tool_mode_executes_and_returns_audit() -> None:
    replies = ["当前共有 2 个系统用户：admin 和 demo_ops。"]
    executor = FakeJavaExecutor()
    app = create_app(
        settings=RuntimeSettings(internal_token="tok-1", checkpointer_backend="memory"),
        model_builder=lambda cfg, timeout: ScriptedChatModel(replies=replies),
        java_executor=executor,
    )

    async with app.router.lifespan_context(app):
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            resp = await client.post(
                "/runtime/v1/chat/turn",
                headers={"X-Internal-Token": "tok-1"},
                json={
                    "sessionUuid": "sess-tool-1",
                    "threadId": "sess-tool-1",
                    "conversationId": 1,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "看看系统里有哪些用户",
                    "bearerToken": "jwt-end-user-secret",
                    "primaryModel": _base_model(),
                    "availableTemplates": _templates_catalog(),
                },
            )
            assert resp.status_code == 200
            data = resp.json()
            assert data["route"] == "tool_agent"
            assert data["executed"] is True
            assert data["executionSuccess"] is True
            assert data["auditId"] == 701
            assert "demo_ops" in data["replyText"]
            assert executor.executions[0]["bearer_token"] == "jwt-end-user-secret"


@pytest.mark.asyncio
async def test_subgraph_full_lifecycle_with_vault_ticket_409_recovery_and_zero_secrets() -> None:
    # 1. initial_extract -> {}
    # 2. USER_REPLY "dup_ops" -> {"slots": {"username": "dup_ops"}}
    # 3. USER_REPLY "fresh_ops" after 409 recovery -> {"slots": {"username": "fresh_ops"}}
    replies = [
        json.dumps({"slots": {}}),
        json.dumps({"slots": {"username": "dup_ops"}}),
        json.dumps({"slots": {"username": "fresh_ops"}}),
    ]
    executor = FakeJavaExecutor()
    app = create_app(
        settings=RuntimeSettings(internal_token="tok-2", checkpointer_backend="memory"),
        model_builder=lambda cfg, timeout: ScriptedChatModel(replies=replies),
        java_executor=executor,
    )

    headers = {"X-Internal-Token": "tok-2"}
    catalog = _templates_catalog()

    async with app.router.lifespan_context(app):
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            # Turn 1: Trigger create-user subgraph -> interrupts asking for username
            r1 = await client.post(
                "/runtime/v1/chat/turn",
                headers=headers,
                json={
                    "sessionUuid": "sess-sub-1",
                    "threadId": "sess-sub-1",
                    "conversationId": 2,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "帮我建个账号",
                    "bearerToken": "jwt-secret-token-xyz",
                    "primaryModel": _base_model(),
                    "availableTemplates": catalog,
                },
            )
            assert r1.status_code == 200
            d1 = r1.json()
            assert d1["interrupted"] is True
            assert d1["workflow"]["status"] == "SLOT_COLLECTING"
            assert d1["workflow"]["currentSlotKey"] == "username"

            # Turn 2: Natural language reply with username -> interrupts asking for PASSWORD
            r2 = await client.post(
                "/runtime/v1/chat/turn",
                headers=headers,
                json={
                    "sessionUuid": "sess-sub-1",
                    "threadId": "sess-sub-1",
                    "conversationId": 2,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "叫 dup_ops",
                    "bearerToken": "jwt-secret-token-xyz",
                    "primaryModel": _base_model(),
                    "availableTemplates": catalog,
                },
            )
            d2 = r2.json()
            assert d2["interrupted"] is True
            assert d2["workflow"]["currentSlotKey"] == "password"
            assert d2["workflow"]["currentSlotSensitive"] is True

            # Turn 3: Resume with anonymous vault ticket -> interrupts with WAITING_CONFIRM card
            r3 = await client.post(
                "/runtime/v1/chat/resume",
                headers=headers,
                json={
                    "sessionUuid": "sess-sub-1",
                    "threadId": "sess-sub-1",
                    "conversationId": 2,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "action": "SECURE_SLOT",
                    "slotKey": "password",
                    "vaultTicket": "vault://tk_abcdef123456",
                    "bearerToken": "jwt-secret-token-xyz",
                    "primaryModel": _base_model(),
                    "availableTemplates": catalog,
                },
            )
            d3 = r3.json()
            assert d3["interrupted"] is True
            assert d3["workflow"]["status"] == "WAITING_CONFIRM"
            assert d3["workflow"]["pendingConfirmation"]["maskedParams"]["password"] == "******（已安全录入）"

            # Turn 4: Confirm -> hits HTTP 409 -> automatically rolls back ONLY username!
            r4 = await client.post(
                "/runtime/v1/chat/resume",
                headers=headers,
                json={
                    "sessionUuid": "sess-sub-1",
                    "threadId": "sess-sub-1",
                    "conversationId": 2,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "action": "CONFIRM",
                    "bearerToken": "jwt-secret-token-xyz",
                    "primaryModel": _base_model(),
                    "availableTemplates": catalog,
                },
            )
            d4 = r4.json()
            assert d4["interrupted"] is True
            assert d4["workflow"]["status"] == "SLOT_COLLECTING"
            assert d4["workflow"]["currentSlotKey"] == "username"
            assert "已存在" in d4["replyText"]

            # Turn 5: Provide new username -> jumps straight back to WAITING_CONFIRM (password preserved!)
            r5 = await client.post(
                "/runtime/v1/chat/turn",
                headers=headers,
                json={
                    "sessionUuid": "sess-sub-1",
                    "threadId": "sess-sub-1",
                    "conversationId": 2,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "换个名字 fresh_ops",
                    "bearerToken": "jwt-secret-token-xyz",
                    "primaryModel": _base_model(),
                    "availableTemplates": catalog,
                },
            )
            d5 = r5.json()
            assert d5["interrupted"] is True
            assert d5["workflow"]["status"] == "WAITING_CONFIRM"

            # Turn 6: Confirm -> executes with fresh_ops + original vault ticket -> COMPLETED
            r6 = await client.post(
                "/runtime/v1/chat/resume",
                headers=headers,
                json={
                    "sessionUuid": "sess-sub-1",
                    "threadId": "sess-sub-1",
                    "conversationId": 2,
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "action": "CONFIRM",
                    "bearerToken": "jwt-secret-token-xyz",
                    "primaryModel": _base_model(),
                    "availableTemplates": catalog,
                },
            )
            d6 = r6.json()
            assert d6["interrupted"] is False
            assert d6["executed"] is True
            assert d6["executionSuccess"] is True
            assert d6["auditId"] == 703
            assert "fresh_ops" in d6["replyText"]
            assert executor.executions[-1]["slot_values"]["password"] == "vault://tk_abcdef123456"

            # Security red-line assertion: Checkpointer must contain ZERO JWT & ZERO API Key
            saver = app.state.checkpointer_manager.saver
            ckpt = await saver.aget_tuple({"configurable": {"thread_id": "sess-sub-1"}})
            assert ckpt is not None
            serialized = repr(ckpt.checkpoint)
            assert "jwt-secret-token-xyz" not in serialized
            assert "sk-never-persist-in-checkpoint" not in serialized
