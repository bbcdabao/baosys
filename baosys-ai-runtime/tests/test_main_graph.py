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
