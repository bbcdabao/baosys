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
