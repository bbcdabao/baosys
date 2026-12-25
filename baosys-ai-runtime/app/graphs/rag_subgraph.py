"""LangGraph RAG question-answering node/subgraph with strict permission pre-filtering and citations."""

from __future__ import annotations

import re
from typing import Any

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage
from langchain_core.runnables import RunnableConfig

from app.core.llm import ModelBuilder, build_chat_model
from app.rag.store import RagService
from app.schemas.chat import RuntimeModelConfig

_FOLLOWUP_HINT_RE = re.compile(
    r"(它|这个|那个|这些|那些|刚才|前面|上面|上述|其|呢$|吗$|怎么申请|怎么办|多少钱|有效期|限制|规则)"
)


def _expand_followup_query(user_text: str, recent_history: list[tuple[str, str]]) -> str:
    """Enrich short/anaphoric follow-up questions with the most recent user turn for higher recall."""
    cleaned = (user_text or "").strip()
    if not cleaned or not recent_history:
        return cleaned
    should_expand = len(cleaned) <= 22 or bool(_FOLLOWUP_HINT_RE.search(cleaned))
    if not should_expand:
        return cleaned

    prev_user_turns = [text.strip() for role, text in recent_history if role == "USER" and text.strip()]
    if not prev_user_turns:
        return cleaned
    anchor = prev_user_turns[-1][:120]
    if anchor in cleaned:
        return cleaned
    return f"{anchor} {cleaned}"


async def execute_rag_qa(
    *,
    user_text: str,
    matched_kb_ids: list[int],
    config: RunnableConfig,
    recent_history: list[tuple[str, str]] | None = None,
) -> dict[str, Any]:
    """Retrieve authorized knowledge snippets and generate a grounded streaming answer with citations."""
    cfg = dict(config.get("configurable") or {})
    rag_service: RagService | None = cfg.get("rag_service")
    primary_model: RuntimeModelConfig = cfg["primary_model"]
    embedding_model: RuntimeModelConfig | None = cfg.get("embedding_model")
    rerank_model: RuntimeModelConfig | None = cfg.get("rerank_model")
    timeout = float(cfg.get("llm_timeout_seconds", 90.0))
    builder: ModelBuilder = cfg.get("model_builder", build_chat_model)
    voice_reply = bool(cfg.get("voice_reply", False))

    if rag_service is None:
        return {
            "reply_text": "知识库检索服务尚未初始化，请稍后重试。",
            "citations": [],
            "model_used": primary_model.model_name,
        }

    history = list(recent_history or [])
    retrieval_query = _expand_followup_query(user_text, history)

    search_result = await rag_service.search(
        query=retrieval_query,
        account_id=int(cfg["account_id"]),
        permissions=list(cfg.get("permissions") or []),
        knowledge_base_ids=matched_kb_ids,
        top_k=5,
        use_rerank=rerank_model is not None,
        embedding_model=embedding_model,
        rerank_model=rerank_model,
    )
    hits: list[dict[str, Any]] = list(search_result.get("hits") or [])
    if not hits:
        return {
            "reply_text": "在当前您有权访问的企业知识库中，暂未检索到与该问题直接相关的资料。",
            "citations": [],
            "model_used": primary_model.model_name,
        }

    context_blocks = []
    for hit in hits:
        header = f"[{hit['index']}] 来源：《{hit['documentTitle']}》（知识库：{hit['knowledgeBaseName']}"
        if hit.get("sectionTitle"):
            header += f"，章节：{hit['sectionTitle']}"
        header += "）"
        context_blocks.append(f"{header}\n{hit['snippet']}")
    context_text = "\n\n".join(context_blocks)

    system_prompt = (
        "你是 BaoSys 企业级知识库智能问答助手。请严格依据下方提供的参考资料回答用户问题：\n"
        "1. 只能陈述参考资料中有明确依据的内容，严禁编造规章、数字、审批红线或未提及的事实；\n"
        "2. 在引用对应观点处使用 [1]、[2] 标注参考来源编号；\n"
        "3. 若参考资料不足以完整回答，请明确说明缺失部分。"
    )
    if voice_reply:
        system_prompt += "\n4. 当前为语音播报模式，请尽量组织为自然简洁的口语段落，避免冗长表格。"

    history_block = ""
    if history:
        recent_lines = [
            f"{'用户' if role == 'USER' else '助手'}：{text[:160]}"
            for role, text in history[-4:]
            if text.strip()
        ]
        if recent_lines:
            history_block = "最近对话上下文：\n" + "\n".join(recent_lines) + "\n\n"

    model = builder(primary_model, timeout)
    ai_message = await model.ainvoke(
        [
            SystemMessage(content=system_prompt),
            HumanMessage(content=f"{history_block}参考资料：\n{context_text}\n\n用户问题：{user_text}"),
        ],
        config=config,
    )
    reply_text = (
        ai_message.content if isinstance(ai_message.content, str) else str(ai_message.content)
    ).strip()
    if not isinstance(ai_message, AIMessage):
        ai_message = AIMessage(content=reply_text)

    return {
        "ai_message": ai_message,
        "reply_text": reply_text,
        "citations": hits,
        "model_used": primary_model.model_name,
    }
