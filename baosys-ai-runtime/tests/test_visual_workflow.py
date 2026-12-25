"""Phase 4 unit tests for safe expression engine, dynamic DSL compiler, LRU caching,
human_input interrupt/resume, sub_workflow depth guard, and main_graph visual workflow dispatch."""

from __future__ import annotations

from typing import Any

import pytest
from langchain_core.messages import AIMessage, HumanMessage
from langgraph.checkpoint.memory import MemorySaver
from langgraph.types import Command

from app.dsl.compiler import DslWorkflowCompiler
from app.dsl.expressions import evaluate_condition, mask_sensitive_preview, render_value
from app.graphs.main_graph import compile_main_graph
from app.schemas.chat import RuntimeModelConfig, RuntimeVisualWorkflowSpec


class _StubModel:
    def __init__(self, reply: str) -> None:
        self._reply = reply

    async def ainvoke(self, messages: Any, config: Any = None) -> AIMessage:
        _ = (messages, config)
        return AIMessage(content=self._reply)


class _StubRagService:
    async def search(self, **kwargs: Any) -> dict[str, Any]:
        _ = kwargs
        return {
            "hits": [
                {
                    "kbId": 1,
                    "kbName": "IT 安全规范",
                    "documentId": 11,
                    "documentTitle": "外包账号管理制度",
                    "chunkIndex": 0,
                    "snippet": "外包账号默认有效期不超过 90 天。",
                    "score": 0.92,
                }
            ]
        }


class _StubJavaExecutor:
    def __init__(self) -> None:
        self.calls: list[dict[str, Any]] = []

    async def execute_http(self, **kwargs: Any) -> dict[str, Any]:
        self.calls.append(kwargs)
        return {
            "success": True,
            "httpStatus": 200,
            "extractedData": {"userId": 999, "username": "ext_liming"},
            "auditId": 888,
        }


def _model_cfg() -> RuntimeModelConfig:
    return RuntimeModelConfig(
        providerId=1,
        protocol="OPENAI_COMPATIBLE",
        baseUrl="https://example.invalid/v1",
        modelName="qwen-plus",
        apiKey="sk-test",
    )


def test_safe_expressions_zero_eval_and_masking() -> None:
    ctx = {
        "n_start": {"userQuery": "外包入职"},
        "n_extract": {"username": "ext_liming", "expireDays": 90},
        "n_pwd": {"ticket": "vault://tk_abc123"},
        "n_confirm": {"confirmed": True},
    }
    assert render_value("欢迎 {{n_extract.username}} ({{n_extract.expireDays}}天)", ctx) == (
        "欢迎 ext_liming (90天)"
    )
    assert evaluate_condition("{{n_confirm.confirmed}} == true and {{n_extract.expireDays}} <= 90", ctx)
    assert not evaluate_condition("{{n_confirm.confirmed}} == false", ctx)
    assert not evaluate_condition("__import__('os').system('id')", ctx)

    masked = mask_sensitive_preview({"password": "vault://tk_abc123", "user": "ext_liming"})
    assert masked["password"] == "******"
    assert masked["user"] == "ext_liming"


def test_dsl_compiler_lru_cache_hits_on_same_version_and_hash() -> None:
    compiler = DslWorkflowCompiler(max_cache_size=4)
    dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {"id": "n_end", "type": "end", "label": "结束", "config": {"replyTemplate": "OK"}},
        ],
        "edges": [{"id": "e1", "source": "n_start", "target": "n_end"}],
    }
    g1 = compiler.compile_cached(workflow_id=7, version=1, dsl=dsl)
    g2 = compiler.compile_cached(workflow_id=7, version=1, dsl=dsl)
    g3 = compiler.compile_cached(workflow_id=7, version=2, dsl=dsl)

    assert g1 is g2
    assert g1 is not g3


@pytest.mark.asyncio
async def test_main_graph_dispatches_visual_workflow_with_password_and_confirm_interrupts() -> None:
    onboarding_dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {
                "id": "n_kb",
                "type": "knowledge_retrieval",
                "label": "制度检索",
                "config": {"queryTemplate": "{{n_start.userQuery}}", "topK": 3, "useRerank": False},
            },
            {
                "id": "n_extract",
                "type": "llm",
                "label": "抽取账号",
                "config": {"jsonMode": True, "prompt": "{{n_kb.context}} {{n_start.userQuery}}"},
            },
            {
                "id": "n_pwd",
                "type": "human_input",
                "label": "密码保险箱",
                "config": {
                    "widgetType": "PASSWORD",
                    "slotKey": "initialPassword",
                    "label": "初始密码",
                    "sensitive": True,
                    "prompt": "请输入密码",
                },
            },
            {
                "id": "n_confirm",
                "type": "human_input",
                "label": "二次确认",
                "config": {
                    "widgetType": "CONFIRM_CARD",
                    "riskLevel": "WRITE",
                    "promptTemplate": "确认创建 {{n_extract.username}}?",
                },
            },
            {"id": "n_branch", "type": "condition", "label": "判断确认", "config": {}},
            {
                "id": "n_api",
                "type": "http_api",
                "label": "建号接口",
                "config": {
                    "targetServiceCode": "MGR",
                    "method": "POST",
                    "path": "/api/baosys-manager/v1/users",
                    "sensitiveKeys": ["password"],
                    "bodyTemplate": {
                        "username": "{{n_extract.username}}",
                        "password": "{{n_pwd.ticket}}",
                    },
                },
            },
            {
                "id": "n_end",
                "type": "end",
                "label": "完成",
                "config": {"replyTemplate": "已创建 {{n_extract.username}}，审计={{n_api.auditId}}"},
            },
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_kb"},
            {"id": "e2", "source": "n_kb", "target": "n_extract"},
            {"id": "e3", "source": "n_extract", "target": "n_pwd"},
            {"id": "e4", "source": "n_pwd", "target": "n_confirm"},
            {"id": "e5", "source": "n_confirm", "target": "n_branch"},
            {
                "id": "e6",
                "source": "n_branch",
                "target": "n_api",
                "condition": "{{n_confirm.confirmed}} == true",
            },
            {"id": "e7", "source": "n_api", "target": "n_end"},
        ],
    }

    wf_spec = RuntimeVisualWorkflowSpec(
        id=42,
        workflowCode="wf_contractor_onboarding",
        name="外包入职建号",
        description="外包建号",
        targetSystemCode="MGR",
        exposureMode="SUBGRAPH",
        version=3,
        sampleUtterances=["给外包新人开个测试账号"],
        dsl=onboarding_dsl,
    )

    java_exec = _StubJavaExecutor()
    saver = MemorySaver()
    graph = compile_main_graph(saver)
    run_config = {
        "configurable": {
            "session_uuid": "sess-wf-1",
            "thread_id": "sess-wf-1",
            "account_id": 1001,
            "permissions": ["MGR:user:add"],
            "source_system_code": "MGR",
            "bearer_token": "Bearer mock",
            "primary_model": _model_cfg(),
            "available_workflows": [wf_spec],
            "available_templates": [],
            "available_knowledge_bases": [],
            "model_builder": lambda cfg, timeout: _StubModel('{"username": "ext_liming"}'),
            "rag_service": _StubRagService(),
            "java_executor": java_exec,
            "trace_id": "tr-wf-1",
        }
    }

    # Turn 1: Exact sample hits visual_workflow_dispatch -> pauses at PASSWORD human_input
    await graph.ainvoke(
        {"messages": [HumanMessage(content="给外包新人开个测试账号")]},
        config=run_config,
    )
    snap1 = await graph.aget_state(run_config)
    assert snap1.values["route"] == "visual_workflow_dispatch"
    assert snap1.values["matched_workflow_id"] == 42
    assert snap1.values["matched_workflow_version"] == 3
    assert snap1.tasks and snap1.tasks[0].interrupts

    # Turn 2: Submit anonymous vault ticket (zero raw password in state) -> pauses at CONFIRM_CARD
    await graph.ainvoke(
        Command(resume={"action": "SECURE_SLOT", "slotKey": "initialPassword", "vaultTicket": "vault://tk_xyz"}),
        config=run_config,
    )
    snap2 = await graph.aget_state(run_config)
    assert snap2.tasks and snap2.tasks[0].interrupts
    confirm_payload = snap2.tasks[0].interrupts[0].value
    assert "ext_liming" in str(confirm_payload.get("replyText", ""))

    # Turn 3: Confirm -> executes Java HTTP callback with vault ticket -> finishes cleanly
    await graph.ainvoke(Command(resume={"action": "CONFIRM"}), config=run_config)
    snap3 = await graph.aget_state(run_config)
    assert not (snap3.tasks and snap3.tasks[0].interrupts)
    assert snap3.values["executed"] is True
    assert snap3.values["audit_id"] == 888
    assert "ext_liming" in snap3.values["reply_text"]
    assert len(java_exec.calls) == 1
    assert java_exec.calls[0]["slot_values"]["password"] == "vault://tk_xyz"


@pytest.mark.asyncio
async def test_human_input_text_and_password_cancel_stops_before_http_api() -> None:
    dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {
                "id": "n_text",
                "type": "human_input",
                "label": "输入备注",
                "config": {"widgetType": "TEXT", "slotKey": "remark", "label": "备注", "prompt": "请输入备注"},
            },
            {
                "id": "n_api",
                "type": "http_api",
                "label": "危险写操作",
                "config": {
                    "targetServiceCode": "MGR",
                    "method": "POST",
                    "path": "/api/baosys-manager/v1/users",
                    "bodyTemplate": {"remark": "{{n_text.value}}"},
                },
            },
            {"id": "n_end", "type": "end", "label": "完成", "config": {"replyTemplate": "完成"}},
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_text"},
            {"id": "e2", "source": "n_text", "target": "n_api"},
            {"id": "e3", "source": "n_api", "target": "n_end"},
        ],
    }
    wf_spec = RuntimeVisualWorkflowSpec(
        id=91,
        workflowCode="wf_cancel_guard",
        name="取消保护测试",
        description="验证普通输入节点取消不执行下游 HTTP",
        targetSystemCode="MGR",
        exposureMode="SUBGRAPH",
        version=1,
        sampleUtterances=["测试取消保护"],
        dsl=dsl,
    )
    java_exec = _StubJavaExecutor()
    graph = compile_main_graph(MemorySaver())
    run_config = {
        "configurable": {
            "session_uuid": "sess-cancel-1",
            "thread_id": "sess-cancel-1",
            "account_id": 1001,
            "permissions": ["MGR:user:add"],
            "source_system_code": "MGR",
            "bearer_token": "Bearer mock",
            "primary_model": _model_cfg(),
            "available_workflows": [wf_spec],
            "available_templates": [],
            "available_knowledge_bases": [],
            "model_builder": lambda cfg, timeout: _StubModel("ok"),
            "java_executor": java_exec,
            "trace_id": "tr-cancel-1",
        }
    }

    await graph.ainvoke({"messages": [HumanMessage(content="测试取消保护")]}, config=run_config)
    snap1 = await graph.aget_state(run_config)
    assert snap1.tasks and snap1.tasks[0].interrupts

    await graph.ainvoke(Command(resume={"action": "CANCEL"}), config=run_config)
    snap2 = await graph.aget_state(run_config)
    assert not (snap2.tasks and snap2.tasks[0].interrupts)
    assert len(java_exec.calls) == 0
    assert snap2.values["executed"] is False
    assert snap2.values["workflow_view"]["status"] == "CANCELLED"
    assert "取消" in snap2.values["reply_text"]


@pytest.mark.asyncio
async def test_visual_workflow_sse_streams_final_llm_and_resets_expired_interrupt() -> None:
    import json

    from httpx import ASGITransport, AsyncClient
    from langchain_core.callbacks import AsyncCallbackManagerForLLMRun, CallbackManagerForLLMRun
    from langchain_core.language_models.chat_models import BaseChatModel
    from langchain_core.messages import AIMessageChunk, BaseMessage
    from langchain_core.outputs import ChatGeneration, ChatGenerationChunk, ChatResult

    from app.core.config import RuntimeSettings
    from app.main import create_app

    class _ScriptedStreamModel(BaseChatModel):
        responses: list[list[str]]

        @property
        def _llm_type(self) -> str:
            return "scripted-wf-stream"

        def _generate(
            self,
            messages: list[BaseMessage],
            stop: list[str] | None = None,
            run_manager: CallbackManagerForLLMRun | None = None,
            **kwargs: Any,
        ) -> ChatResult:
            _ = messages, stop, run_manager, kwargs
            tokens = self.responses.pop(0) if self.responses else ["ok"]
            return ChatResult(generations=[ChatGeneration(message=AIMessage(content="".join(tokens)))])

        async def _agenerate(
            self,
            messages: list[BaseMessage],
            stop: list[str] | None = None,
            run_manager: AsyncCallbackManagerForLLMRun | None = None,
            **kwargs: Any,
        ) -> ChatResult:
            _ = messages, stop, kwargs
            tokens = self.responses.pop(0) if self.responses else ["ok"]
            for tok in tokens:
                if run_manager is not None:
                    await run_manager.on_llm_new_token(
                        tok,
                        chunk=ChatGenerationChunk(message=AIMessageChunk(content=tok)),
                    )
            return ChatResult(generations=[ChatGeneration(message=AIMessage(content="".join(tokens)))])

    # 1. Visual workflow with intermediate jsonMode LLM + final streaming LLM -> end
    stream_dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {
                "id": "n_extract",
                "type": "llm",
                "label": "抽取JSON",
                "config": {"jsonMode": True, "prompt": "{{n_start.userQuery}}"},
            },
            {
                "id": "n_summary",
                "type": "llm",
                "label": "流式总结",
                "config": {"jsonMode": False, "prompt": "总结 {{n_extract.topic}}"},
            },
            {
                "id": "n_end",
                "type": "end",
                "label": "结束",
                "config": {"replyTemplate": "{{n_summary.text}}"},
            },
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_extract"},
            {"id": "e2", "source": "n_extract", "target": "n_summary"},
            {"id": "e3", "source": "n_summary", "target": "n_end"},
        ],
    }

    # 2. Interrupting workflow for resetInterrupted test
    pause_dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {
                "id": "n_input",
                "type": "human_input",
                "label": "人工输入",
                "config": {"widgetType": "TEXT", "slotKey": "note", "label": "备注", "prompt": "请填写备注"},
            },
            {"id": "n_end", "type": "end", "label": "结束", "config": {"replyTemplate": "完成"}},
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_input"},
            {"id": "e2", "source": "n_input", "target": "n_end"},
        ],
    }

    scripted_outputs = [
        ['{"topic": "会话安全"}'],
        ["巡检", "完成：", "一切正常。"],
        ['{"intent": "CHAT"}'],
        ["这是", "重置后的", "全新闲聊回复。"],
    ]
    model_instance = _ScriptedStreamModel(responses=scripted_outputs)
    app = create_app(
        settings=RuntimeSettings(internal_token="wf-tok", checkpointer_backend="memory"),
        model_builder=lambda cfg, timeout: model_instance,
    )
    headers = {"X-Internal-Token": "wf-tok"}
    model_dict = {
        "id": 1,
        "providerCode": "qwen",
        "protocol": "OPENAI_COMPATIBLE",
        "baseUrl": "https://example.invalid/v1",
        "modelName": "qwen-plus",
        "apiKey": "sk-test",
    }

    async with app.router.lifespan_context(app):
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            resp = await client.post(
                "/runtime/v1/chat/stream",
                headers=headers,
                json={
                    "sessionUuid": "sess-wf-stream",
                    "threadId": "sess-wf-stream",
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "执行流式巡检",
                    "primaryModel": model_dict,
                    "availableWorkflows": [
                        {
                            "id": 101,
                            "workflowCode": "wf_stream_test",
                            "name": "流式巡检",
                            "description": "流式巡检",
                            "targetSystemCode": "MGR",
                            "exposureMode": "TOOL",
                            "version": 1,
                            "sampleUtterances": ["执行流式巡检"],
                            "dsl": stream_dsl,
                        }
                    ],
                },
            )
            assert resp.status_code == 200
            deltas: list[str] = []
            for block in resp.text.split("\n\n"):
                if "event: delta" in block:
                    for line in block.splitlines():
                        if line.startswith("data:"):
                            deltas.append(json.loads(line[5:].strip())["text"])
            # Intermediate JSON output MUST NOT leak to user stream; final LLM tokens stream live
            assert deltas == ["巡检", "完成：", "一切正常。"]

            # Pause thread in human_input, then send a new turn with resetInterrupted=True
            pause_resp = await client.post(
                "/runtime/v1/chat/turn",
                headers=headers,
                json={
                    "sessionUuid": "sess-expire-1",
                    "threadId": "sess-expire-1",
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "开启挂起流程",
                    "primaryModel": model_dict,
                    "availableWorkflows": [
                        {
                            "id": 102,
                            "workflowCode": "wf_pause_test",
                            "name": "挂起流程",
                            "description": "挂起测试",
                            "targetSystemCode": "MGR",
                            "exposureMode": "SUBGRAPH",
                            "version": 1,
                            "sampleUtterances": ["开启挂起流程"],
                            "dsl": pause_dsl,
                        }
                    ],
                },
            )
            assert pause_resp.status_code == 200
            assert pause_resp.json()["interrupted"] is True

            fresh_resp = await client.post(
                "/runtime/v1/chat/turn",
                headers=headers,
                json={
                    "sessionUuid": "sess-expire-1",
                    "threadId": "sess-expire-1",
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "今天天气怎么样",
                    "resetInterrupted": True,
                    "primaryModel": model_dict,
                    "availableWorkflows": [
                        {
                            "id": 102,
                            "workflowCode": "wf_pause_test",
                            "name": "挂起流程",
                            "description": "挂起测试",
                            "targetSystemCode": "MGR",
                            "exposureMode": "SUBGRAPH",
                            "version": 1,
                            "sampleUtterances": ["开启挂起流程"],
                            "dsl": pause_dsl,
                        }
                    ],
                },
            )
            assert fresh_resp.status_code == 200
            fresh_data = fresh_resp.json()
            assert fresh_data["interrupted"] is False
            assert fresh_data["route"] == "direct_chat"
            assert "全新闲聊回复" in fresh_data["replyText"]


@pytest.mark.asyncio
async def test_interactive_dry_run_interrupt_and_multi_step_resume() -> None:
    from httpx import ASGITransport, AsyncClient

    from app.core.config import RuntimeSettings
    from app.main import create_app

    dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {
                "id": "n_pwd",
                "type": "human_input",
                "label": "密码框",
                "config": {
                    "widgetType": "PASSWORD",
                    "slotKey": "pwd",
                    "label": "初始密码",
                    "sensitive": True,
                    "prompt": "请输入密码",
                },
            },
            {
                "id": "n_confirm",
                "type": "human_input",
                "label": "确认卡",
                "config": {
                    "widgetType": "CONFIRM_CARD",
                    "riskLevel": "WRITE",
                    "promptTemplate": "确认提交吗？",
                },
            },
            {"id": "n_branch", "type": "condition", "label": "是否确认", "config": {}},
            {
                "id": "n_http",
                "type": "http_api",
                "label": "调用建号",
                "config": {
                    "targetServiceCode": "MGR",
                    "method": "POST",
                    "path": "/api/baosys-manager/v1/users",
                    "bodyTemplate": {"password": "{{n_pwd.vaultTicket}}"},
                },
            },
            {
                "id": "n_end",
                "type": "end",
                "label": "完成",
                "config": {"replyTemplate": "沙箱执行完成"},
            },
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_pwd"},
            {"id": "e2", "source": "n_pwd", "target": "n_confirm"},
            {"id": "e3", "source": "n_confirm", "target": "n_branch"},
            {
                "id": "e4",
                "source": "n_branch",
                "target": "n_http",
                "condition": "{{n_confirm.approved}} == true",
            },
            {"id": "e5", "source": "n_http", "target": "n_end"},
        ],
    }

    app = create_app(
        settings=RuntimeSettings(internal_token="dry-tok", checkpointer_backend="memory"),
        model_builder=lambda cfg, timeout: _StubModel("ok"),
    )
    headers = {"X-Internal-Token": "dry-tok"}
    model_dict = {
        "id": 1,
        "providerCode": "qwen",
        "protocol": "OPENAI_COMPATIBLE",
        "baseUrl": "https://example.invalid/v1",
        "modelName": "qwen-plus",
        "apiKey": "sk-test",
    }

    async with app.router.lifespan_context(app):
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            # Step 1: Initial dry-run pauses at PASSWORD human_input and returns dryRunId
            r1 = await client.post(
                "/runtime/v1/workflows/dry-run",
                headers=headers,
                json={
                    "workflowId": 501,
                    "workflowCode": "wf_interactive_dryrun",
                    "version": 0,
                    "dsl": dsl,
                    "accountId": 101,
                    "permissions": ["MGR:user:add"],
                    "userQuery": "测试交互沙箱",
                    "inputs": {},
                    "executeHttp": False,
                    "primaryModel": model_dict,
                },
            )
            assert r1.status_code == 200
            d1 = r1.json()
            assert d1["success"] is True
            assert d1["interrupted"] is True
            assert d1["dryRunId"]
            dry_run_id = d1["dryRunId"]

            # Step 2: Resume with vault ticket -> pauses at CONFIRM_CARD
            r2 = await client.post(
                "/runtime/v1/workflows/dry-run",
                headers=headers,
                json={
                    "workflowId": 501,
                    "workflowCode": "wf_interactive_dryrun",
                    "version": 0,
                    "dsl": dsl,
                    "accountId": 101,
                    "permissions": ["MGR:user:add"],
                    "userQuery": "",
                    "executeHttp": False,
                    "primaryModel": model_dict,
                    "dryRunId": dry_run_id,
                    "resumeAction": "SECURE_SLOT",
                    "resumeSlotKey": "pwd",
                    "resumeVaultTicket": "vault://tk_dryrun_999",
                },
            )
            assert r2.status_code == 200
            d2 = r2.json()
            assert d2["success"] is True
            assert d2["interrupted"] is True
            assert d2["interruptPayload"]["type"] == "CONFIRM"

            # Step 3: Confirm -> reaches mocked HTTP preview & finishes cleanly
            r3 = await client.post(
                "/runtime/v1/workflows/dry-run",
                headers=headers,
                json={
                    "workflowId": 501,
                    "workflowCode": "wf_interactive_dryrun",
                    "version": 0,
                    "dsl": dsl,
                    "accountId": 101,
                    "permissions": ["MGR:user:add"],
                    "userQuery": "",
                    "executeHttp": False,
                    "primaryModel": model_dict,
                    "dryRunId": dry_run_id,
                    "resumeAction": "CONFIRM",
                },
            )
            assert r3.status_code == 200
            d3 = r3.json()
            assert d3["success"] is True
            assert d3["interrupted"] is False
            assert d3["replyText"] == "沙箱执行完成"
            trace_ids = [t["nodeId"] for t in d3["nodeTraces"]]
            assert "n_http" in trace_ids
            assert "n_end" in trace_ids

            # Step 4: Finished dry-run session is evicted; reusing dryRunId reports expired
            r4 = await client.post(
                "/runtime/v1/workflows/dry-run",
                headers=headers,
                json={
                    "workflowId": 501,
                    "workflowCode": "wf_interactive_dryrun",
                    "version": 0,
                    "dsl": dsl,
                    "accountId": 101,
                    "permissions": ["MGR:user:add"],
                    "userQuery": "",
                    "executeHttp": False,
                    "primaryModel": model_dict,
                    "dryRunId": dry_run_id,
                    "resumeAction": "CONFIRM",
                },
            )
            assert r4.status_code == 200
            assert r4.json()["success"] is False
            assert "过期" in (r4.json()["errorMessage"] or "")


@pytest.mark.asyncio
async def test_unified_workflow_mini_form_bound_template_and_409_recovery_loop() -> None:
    """Verify unified VisualWorkflow handles MINI_FORM remote widgets, bound API templates,
    HTTP 409 error recovery loop, stepResults passthrough, and zero-secret checkpointer."""
    from httpx import ASGITransport, AsyncClient

    from app.core.config import RuntimeSettings
    from app.main import create_app

    class _BoundTemplateExecutor:
        def __init__(self) -> None:
            self.widget_calls: list[dict[str, Any]] = []
            self.step_calls: list[dict[str, Any]] = []

        async def load_widget_fields(self, **kwargs: Any) -> list[dict[str, Any]]:
            self.widget_calls.append(kwargs)
            return [
                {
                    "slotKey": "username",
                    "label": "账户登录名",
                    "valueType": "STRING",
                    "widgetType": "TEXT",
                    "required": True,
                    "sensitive": False,
                    "currentValue": kwargs.get("current_values", {}).get("username"),
                    "options": [],
                    "validation": {},
                },
                {
                    "slotKey": "permissions",
                    "label": "系统权限树",
                    "valueType": "STRING_LIST",
                    "widgetType": "TREE_SELECT",
                    "required": False,
                    "sensitive": False,
                    "options": [{"label": "后台管理", "value": "MGR"}],
                    "validation": {},
                },
                {
                    "slotKey": "password",
                    "label": "初始密码",
                    "valueType": "PASSWORD",
                    "widgetType": "PASSWORD",
                    "required": True,
                    "sensitive": True,
                    "options": [],
                    "validation": {},
                },
            ]

        async def execute_template_steps(self, **kwargs: Any) -> dict[str, Any]:
            self.step_calls.append(kwargs)
            slots = kwargs["slot_values"]
            if slots.get("username") == "dup_ops":
                return {
                    "success": False,
                    "httpStatus": 409,
                    "bizCode": "USER_409_001",
                    "errorMessage": "账户名已存在",
                    "auditId": 901,
                    "stepResults": [],
                }
            return {
                "success": True,
                "httpStatus": 200,
                "extractedData": {"id": 88, "username": slots.get("username")},
                "auditId": 902,
                "stepResults": [{"stepKey": "create_user", "success": True, "httpStatus": 200}],
            }

    dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {
                "id": "n_form",
                "type": "human_input",
                "label": "建号微表单",
                "config": {
                    "widgetType": "MINI_FORM",
                    "templateId": 77,
                    "slotKeys": ["username", "permissions", "password"],
                    "prompt": "请填写建号参数",
                },
            },
            {
                "id": "n_api",
                "type": "http_api",
                "label": "调用绑定建号接口",
                "config": {
                    "apiTemplateId": 77,
                    "apiTemplateCode": "mgr_create_user",
                    "slotMappings": {
                        "username": "{{n_form.username}}",
                        "permissions": "{{n_form.permissions}}",
                        "password": "{{n_form.password}}",
                    },
                },
            },
            {"id": "n_check", "type": "condition", "label": "检查409冲突", "config": {}},
            {
                "id": "n_end",
                "type": "end",
                "label": "完成",
                "config": {"replyTemplate": "账户 {{n_form.username}} 创建成功，审计={{n_api.auditId}}"},
            },
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_form"},
            {"id": "e2", "source": "n_form", "target": "n_api"},
            {"id": "e3", "source": "n_api", "target": "n_check"},
            {
                "id": "e4",
                "source": "n_check",
                "target": "n_form",
                "condition": "{{n_api.httpStatus}} == 409",
                "label": "账号重复重填",
            },
            {"id": "e5", "source": "n_check", "target": "n_end", "isDefault": True},
        ],
    }

    executor = _BoundTemplateExecutor()
    app = create_app(
        settings=RuntimeSettings(internal_token="uni-tok", checkpointer_backend="memory"),
        model_builder=lambda cfg, timeout: _StubModel("ok"),
        java_executor=executor,
    )
    headers = {"X-Internal-Token": "uni-tok"}
    model_dict = {
        "id": 1,
        "providerCode": "qwen",
        "protocol": "OPENAI_COMPATIBLE",
        "baseUrl": "https://example.invalid/v1",
        "modelName": "qwen-plus",
        "apiKey": "sk-never-persist-uni",
    }
    wf_catalog = [
        {
            "id": 770,
            "workflowCode": "wf_tpl_mgr_create_user",
            "name": "创建系统账户",
            "description": "新建登录账户",
            "targetSystemCode": "MGR",
            "exposureMode": "SUBGRAPH",
            "version": 1,
            "sampleUtterances": ["帮我建个账号"],
            "dsl": dsl,
        }
    ]

    async with app.router.lifespan_context(app):
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            # Turn 1: Triggers MINI_FORM interrupt and dynamically loads remote TREE_SELECT widget
            r1 = await client.post(
                "/runtime/v1/chat/turn",
                headers=headers,
                json={
                    "sessionUuid": "sess-uni-1",
                    "threadId": "sess-uni-1",
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "message": "帮我建个账号",
                    "bearerToken": "jwt-uni-secret",
                    "primaryModel": model_dict,
                    "availableWorkflows": wf_catalog,
                },
            )
            assert r1.status_code == 200
            d1 = r1.json()
            assert d1["interrupted"] is True
            assert d1["workflow"]["activeWidget"]["mode"] == "MINI_FORM"
            assert len(d1["workflow"]["activeWidget"]["fields"]) == 3
            assert len(executor.widget_calls) == 1

            # Turn 2: Submit duplicate username -> hits HTTP 409 -> loops back to MINI_FORM!
            r2 = await client.post(
                "/runtime/v1/chat/resume",
                headers=headers,
                json={
                    "sessionUuid": "sess-uni-1",
                    "threadId": "sess-uni-1",
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "action": "WIDGET_INPUT",
                    "values": {"username": "dup_ops", "permissions": ["MGR"]},
                    "sensitiveTickets": {"password": "vault://tk_uni_pwd"},
                    "bearerToken": "jwt-uni-secret",
                    "primaryModel": model_dict,
                    "availableWorkflows": wf_catalog,
                },
            )
            assert r2.status_code == 200
            d2 = r2.json()
            assert d2["interrupted"] is True
            assert len(executor.step_calls) == 1

            # Turn 3: Submit fresh username -> succeeds with stepResults & auditId
            r3 = await client.post(
                "/runtime/v1/chat/resume",
                headers=headers,
                json={
                    "sessionUuid": "sess-uni-1",
                    "threadId": "sess-uni-1",
                    "accountId": 101,
                    "sourceSystemCode": "MGR",
                    "action": "WIDGET_INPUT",
                    "values": {"username": "fresh_ops", "permissions": ["MGR"]},
                    "sensitiveTickets": {"password": "vault://tk_uni_pwd"},
                    "bearerToken": "jwt-uni-secret",
                    "primaryModel": model_dict,
                    "availableWorkflows": wf_catalog,
                },
            )
            assert r3.status_code == 200
            d3 = r3.json()
            assert d3["interrupted"] is False
            assert d3["executed"] is True
            assert d3["executionSuccess"] is True
            assert d3["auditId"] == 902
            assert len(d3["stepResults"]) == 1
            assert "fresh_ops" in d3["replyText"]
            assert executor.step_calls[-1]["slot_values"]["password"] == "vault://tk_uni_pwd"

            # Verify zero secrets persisted in Checkpointer
            ckpt = await app.state.checkpointer_manager.saver.aget_tuple(
                {"configurable": {"thread_id": "sess-uni-1"}}
            )
            assert ckpt is not None
            serialized = repr(ckpt.checkpoint)
            assert "jwt-uni-secret" not in serialized
            assert "sk-never-persist-uni" not in serialized
