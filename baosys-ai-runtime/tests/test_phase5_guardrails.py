"""Phase 5 tests for 100+ workflow two-stage intent routing and loop/timeout guardrails."""

from __future__ import annotations

import asyncio
from typing import Any

import pytest
from langchain_core.messages import AIMessage
from langgraph.checkpoint.memory import MemorySaver

from app.dsl.compiler import DslWorkflowCompiler, WorkflowGuardrailError
from app.graphs.two_stage_router import shortlist_candidates
from app.schemas.chat import RuntimeModelConfig, RuntimeVisualWorkflowSpec


def _dummy_wf(idx: int, code: str, name: str, desc: str, sys_code: str = "AI", samples: list[str] | None = None) -> RuntimeVisualWorkflowSpec:
    return RuntimeVisualWorkflowSpec(
        id=idx,
        workflowCode=code,
        name=name,
        description=desc,
        targetSystemCode=sys_code,
        exposureMode="TOOL",
        version=1,
        sampleUtterances=samples or [],
        dsl={},
    )


def test_two_stage_router_shortlists_120_workflows_accurately() -> None:
    workflows = [
        _dummy_wf(
            i,
            f"wf_generic_{i}",
            f"通用报表统计流程{i}",
            f"用于查询第 {i} 号通用运营报表与统计分析",
            sys_code="BI",
        )
        for i in range(1, 120)
    ]
    target = _dummy_wf(
        999,
        "wf_contractor_onboarding",
        "外包入职安全建号",
        "先查 IT 安全规范确定外包账号有效期，再安全采集密码并创建 Manager 用户账号",
        sys_code="MGR",
        samples=["给外包新人开个测试账号", "外包入职建账号"],
    )
    workflows.append(target)

    short_wfs, short_tpls, meta = shortlist_candidates(
        user_text="帮新来的外包同事开个账号并查一下有效期规范",
        source_system_code="MGR",
        workflows=workflows,
        templates=[],
        threshold=12,
        top_k=8,
    )

    assert meta["routerStage"] == "two_stage"
    assert meta["totalCandidates"] == 120
    assert meta["shortlistedCount"] == 8
    assert not short_tpls
    assert any(w.workflow_code == "wf_contractor_onboarding" for w in short_wfs)
    assert short_wfs[0].workflow_code == "wf_contractor_onboarding"


@pytest.mark.asyncio
async def test_workflow_guardrail_trips_on_infinite_loop() -> None:
    compiler = DslWorkflowCompiler()
    loop_dsl = {
        "settings": {"recursionLimit": 6},
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {"id": "n_a", "type": "condition", "label": "循环A", "config": {}},
            {"id": "n_b", "type": "condition", "label": "循环B", "config": {}},
            {"id": "n_end", "type": "end", "label": "结束", "config": {}},
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_a"},
            {"id": "e2", "source": "n_a", "target": "n_b"},
            {"id": "e3", "source": "n_b", "target": "n_a"},
        ],
    }
    compiled = compiler.compile_cached(workflow_id=1, version=1, dsl=loop_dsl, checkpointer=MemorySaver())

    with pytest.raises(WorkflowGuardrailError) as exc_info:
        await compiled.ainvoke(
            {
                "workflow_id": 1,
                "workflow_code": "wf_loop",
                "workflow_version": 1,
                "user_query": "test",
                "inputs": {},
                "step_count": 0,
                "node_outputs": {},
                "node_traces": [],
                "citations": [],
            },
            config={
                "recursion_limit": 25,
                "configurable": {"thread_id": "t-loop", "max_workflow_steps": 6},
            },
        )
    assert exc_info.value.code == "GUARDRAIL_MAX_STEPS"


@pytest.mark.asyncio
async def test_workflow_guardrail_trips_on_slow_node_timeout() -> None:
    class _SlowModel:
        async def ainvoke(self, messages: Any, config: Any = None) -> AIMessage:
            _ = (messages, config)
            await asyncio.sleep(1.5)
            return AIMessage(content="too late")

    compiler = DslWorkflowCompiler()
    slow_dsl = {
        "nodes": [
            {"id": "n_start", "type": "start", "label": "开始", "config": {}},
            {"id": "n_llm", "type": "llm", "label": "慢模型节点", "config": {"prompt": "hi"}},
            {"id": "n_end", "type": "end", "label": "结束", "config": {}},
        ],
        "edges": [
            {"id": "e1", "source": "n_start", "target": "n_llm"},
            {"id": "e2", "source": "n_llm", "target": "n_end"},
        ],
    }
    compiled = compiler.compile_cached(workflow_id=2, version=1, dsl=slow_dsl, checkpointer=MemorySaver())
    model_cfg = RuntimeModelConfig(
        providerId=1,
        protocol="OPENAI_COMPATIBLE",
        baseUrl="https://example.invalid/v1",
        modelName="slow-model",
        apiKey="sk-test",
    )

    with pytest.raises(WorkflowGuardrailError) as exc_info:
        await compiled.ainvoke(
            {
                "workflow_id": 2,
                "workflow_code": "wf_slow",
                "workflow_version": 1,
                "user_query": "test",
                "inputs": {},
                "step_count": 0,
                "node_outputs": {},
                "node_traces": [],
                "citations": [],
            },
            config={
                "configurable": {
                    "thread_id": "t-slow",
                    "primary_model": model_cfg,
                    "model_builder": lambda cfg, timeout: _SlowModel(),
                    "node_timeout_seconds": 0.1,
                }
            },
        )
    assert exc_info.value.code == "GUARDRAIL_NODE_TIMEOUT"
