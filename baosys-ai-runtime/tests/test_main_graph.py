"""Tests for the Phase 1 LangGraph main graph and security isolation invariants."""

from __future__ import annotations

from collections.abc import AsyncIterator
from typing import Any

import pytest
from langchain_core.callbacks import AsyncCallbackManagerForLLMRun, CallbackManagerForLLMRun
from langchain_core.language_models.chat_models import BaseChatModel
from langchain_core.messages import AIMessage, AIMessageChunk, BaseMessage, HumanMessage
from langchain_core.outputs import ChatGeneration, ChatGenerationChunk, ChatResult
from langgraph.checkpoint.memory import MemorySaver

from app.graphs.main_graph import compile_main_graph
from app.schemas.chat import RuntimeModelConfig


class StubStreamingChatModel(BaseChatModel):
    """Deterministic streaming ChatModel stub for offline graph verification."""

    chunks: list[str] = ["你好，", "这是", "流式回复。"]

    @property
    def _llm_type(self) -> str:
        return "stub-streaming"

    def _generate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: CallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        _ = stop, run_manager, kwargs
        user_turns = sum(1 for m in messages if isinstance(m, HumanMessage))
        text = "".join(self.chunks) + f"(turn={user_turns})"
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])

    async def _agenerate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: AsyncCallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        accumulated: list[str] = []
        async for chunk in self._astream(
            messages, stop=stop, run_manager=run_manager, **kwargs
        ):
            accumulated.append(str(chunk.message.content))
        return ChatResult(
            generations=[ChatGeneration(message=AIMessage(content="".join(accumulated)))]
        )

    async def _astream(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: AsyncCallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> AsyncIterator[ChatGenerationChunk]:
        _ = stop, kwargs
        user_turns = sum(1 for m in messages if isinstance(m, HumanMessage))
        for token in [*self.chunks, f"(turn={user_turns})"]:
            chunk = ChatGenerationChunk(message=AIMessageChunk(content=token))
            if run_manager is not None:
                await run_manager.on_llm_new_token(token, chunk=chunk)
            yield chunk


@pytest.mark.asyncio
async def test_main_graph_preserves_multi_turn_memory_without_persisting_secrets() -> None:
    saver = MemorySaver()
    graph = compile_main_graph(saver)
    model_cfg = RuntimeModelConfig(
        providerCode="qwen",
        baseUrl="https://dashscope.aliyuncs.com/compatible-mode/v1",
        modelName="qwen-plus",
        apiKey="sk-super-secret-do-not-persist",
    )

    config = {
        "configurable": {
            "thread_id": "thread-memory-1",
            "account_id": 101,
            "permissions": ["AI:chat:use"],
            "source_system_code": "MGR",
            "voice_reply": True,
            "primary_model": model_cfg,
            "model_builder": lambda cfg, timeout: StubStreamingChatModel(),
        }
    }

    first = await graph.ainvoke({"messages": [HumanMessage(content="第一句话")]}, config=config)
    second = await graph.ainvoke({"messages": [HumanMessage(content="第二句话")]}, config=config)

    assert "turn=1" in first["reply_text"]
    assert "turn=2" in second["reply_text"]
    assert second["model_used"] == "qwen-plus"

    # Security red line: checkpointer snapshot must never contain apiKey or credentials
    checkpoint = await saver.aget_tuple({"configurable": {"thread_id": "thread-memory-1"}})
    assert checkpoint is not None
    serialized = repr(checkpoint.checkpoint)
    assert "sk-super-secret-do-not-persist" not in serialized
    assert "api_key" not in serialized


class _ScriptedRouterModel(BaseChatModel):
    replies: list[str]
    raise_on_first: bool = False
    calls: int = 0

    @property
    def _llm_type(self) -> str:
        return "scripted-router"

    def _generate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: CallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        _ = messages, stop, run_manager, kwargs
        self.calls += 1
        if self.raise_on_first and self.calls == 1:
            raise RuntimeError("router timeout")
        text = self.replies.pop(0) if self.replies else ""
        return ChatResult(generations=[ChatGeneration(message=AIMessage(content=text))])

    async def _agenerate(
        self,
        messages: list[BaseMessage],
        stop: list[str] | None = None,
        run_manager: AsyncCallbackManagerForLLMRun | None = None,
        **kwargs: Any,
    ) -> ChatResult:
        return self._generate(messages, stop=stop, **kwargs)


@pytest.mark.asyncio
async def test_clarify_intent_pauses_with_candidates_and_resumes_to_selected_workflow() -> None:
    import json

    from langgraph.types import Command

    from app.schemas.chat import RuntimeVisualWorkflowSpec

    saver = MemorySaver()
    graph = compile_main_graph(saver)
    model_cfg = RuntimeModelConfig(
        providerCode="qwen",
        baseUrl="https://example.com/v1",
        modelName="qwen-plus",
        apiKey="sk-test",
    )
    wf1 = RuntimeVisualWorkflowSpec(
        id=11,
        workflowCode="wf_user_create",
        name="外包建号",
        description="创建外包测试账号",
        version=1,
        dsl={
            "nodes": [
                {"id": "n_start", "type": "start", "label": "开始", "config": {}},
                {"id": "n_end", "type": "end", "label": "结束", "config": {"replyTemplate": "已执行外包建号流程"}},
            ],
            "edges": [{"id": "e1", "source": "n_start", "target": "n_end"}],
        },
    )
    wf2 = RuntimeVisualWorkflowSpec(
        id=12,
        workflowCode="wf_session_audit",
        name="会话巡检",
        description="巡检在线会话",
        version=1,
        dsl={
            "nodes": [
                {"id": "n_start", "type": "start", "label": "开始", "config": {}},
                {"id": "n_end", "type": "end", "label": "结束", "config": {"replyTemplate": "已执行会话巡检"}},
            ],
            "edges": [{"id": "e1", "source": "n_start", "target": "n_end"}],
        },
    )
    scripted = _ScriptedRouterModel(
        replies=[
            json.dumps(
                {
                    "intent": "VISUAL_WORKFLOW",
                    "confidence": 0.42,
                    "matchedWorkflowCode": "wf_user_create",
                    "clarifyCodes": ["wf_user_create", "wf_session_audit"],
                }
            )
        ]
    )
    cfg = {
        "configurable": {
            "thread_id": "thread-clarify-1",
            "account_id": 101,
            "permissions": ["AI:chat:use"],
            "source_system_code": "MGR",
            "primary_model": model_cfg,
            "available_workflows": [wf1, wf2],
            "model_builder": lambda _c, _t: scripted,
        }
    }

    await graph.ainvoke({"messages": [HumanMessage(content="帮我处理一下账号")]}, config=cfg)
    snap = await graph.aget_state(cfg)
    assert snap.tasks and snap.tasks[0].interrupts
    intr = snap.tasks[0].interrupts[0].value
    assert intr["type"] == "CLARIFY_INTENT"
    assert intr["workflow"]["status"] == "LOOKUP_DISAMBIGUATING"
    assert len(intr["workflow"]["lookupCandidates"]) == 2

    resumed = await graph.ainvoke(
        Command(resume={"action": "USER_REPLY", "message": "1"}),
        config=cfg,
    )
    assert resumed["route"] == "visual_workflow_dispatch"
    assert resumed["reply_text"] == "已执行外包建号流程"


@pytest.mark.asyncio
async def test_router_exception_surfaces_explicit_degradation_notice() -> None:
    from app.schemas.chat import RuntimeVisualWorkflowSpec

    saver = MemorySaver()
    graph = compile_main_graph(saver)
    model_cfg = RuntimeModelConfig(
        providerCode="qwen",
        baseUrl="https://example.com/v1",
        modelName="qwen-plus",
        apiKey="sk-test",
    )
    wf = RuntimeVisualWorkflowSpec(
        id=21,
        workflowCode="wf_demo",
        name="演示流程",
        description="演示",
        version=1,
        dsl={
            "nodes": [
                {"id": "s", "type": "start", "label": "开始", "config": {}},
                {"id": "e", "type": "end", "label": "结束", "config": {}},
            ],
            "edges": [{"id": "e1", "source": "s", "target": "e"}],
        },
    )
    scripted = _ScriptedRouterModel(replies=["这是通用回答。"], raise_on_first=True)
    cfg = {
        "configurable": {
            "thread_id": "thread-router-err-1",
            "account_id": 101,
            "permissions": ["AI:chat:use"],
            "source_system_code": "MGR",
            "primary_model": model_cfg,
            "available_workflows": [wf],
            "model_builder": lambda _c, _t: scripted,
        }
    }

    result = await graph.ainvoke({"messages": [HumanMessage(content="查一下张三的账号")]}, config=cfg)
    assert result["route"] == "direct_chat"
    assert result["router_meta"]["routerError"] == "RuntimeError"
    assert "降级" in result["reply_text"]


@pytest.mark.asyncio
async def test_stage1_semantic_shortlist_uses_cache_and_falls_back_on_error() -> None:
    from app.graphs.two_stage_router import (
        clear_workflow_embedding_cache,
        shortlist_candidates_async,
    )
    from app.schemas.chat import RuntimeVisualWorkflowSpec

    clear_workflow_embedding_cache()
    workflows = [
        RuntimeVisualWorkflowSpec(
            id=i,
            workflowCode=f"wf_{i}",
            name=f"业务流程{i}",
            description="财务凭证核销" if i == 5 else f"常规运维操作{i}",
            version=1,
            dsl={},
        )
        for i in range(1, 16)
    ]
    embed_cfg = RuntimeModelConfig(
        providerCode="qwen",
        baseUrl="https://example.com/v1",
        modelName="text-embedding-v3",
        apiKey="sk-emb",
    )

    class _CountingEmbedder:
        def __init__(self) -> None:
            self.calls = 0
            self.total_texts = 0

        async def embed_texts(self, texts: list[str], model_config: RuntimeModelConfig) -> list[list[float]]:
            _ = model_config
            self.calls += 1
            self.total_texts += len(texts)
            return [
                [1.0, 0.0] if ("报销" in t or "财务" in t) else [0.0, 1.0]
                for t in texts
            ]

    embedder = _CountingEmbedder()
    picked1, meta1 = await shortlist_candidates_async(
        "员工差旅报销审批", "FIN", workflows, threshold=10, top_k=3,
        embedding_model=embed_cfg, embedding_client=embedder,
    )
    assert meta1["semanticBoost"] is True
    assert picked1[0].id == 5
    first_total = embedder.total_texts

    # Second call should only embed the new user query (all 15 workflows hit cache)
    picked2, meta2 = await shortlist_candidates_async(
        "差旅报销怎么走", "FIN", workflows, threshold=10, top_k=3,
        embedding_model=embed_cfg, embedding_client=embedder,
    )
    assert meta2["semanticBoost"] is True
    assert picked2[0].id == 5
    assert embedder.total_texts == first_total + 1

    class _BrokenEmbedder:
        async def embed_texts(self, texts: list[str], model_config: RuntimeModelConfig) -> list[list[float]]:
            _ = texts, model_config
            raise RuntimeError("embedding down")

    clear_workflow_embedding_cache()
    _, meta3 = await shortlist_candidates_async(
        "常规运维操作3", "OPS", workflows, threshold=10, top_k=3,
        embedding_model=embed_cfg, embedding_client=_BrokenEmbedder(),
    )
    assert meta3["semanticBoost"] is False
    assert meta3["routerStage"] == "two_stage"
