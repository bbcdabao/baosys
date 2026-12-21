"""Chat, template catalog, resume, and model routing contracts exchanged with Java control plane."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field


class RuntimeModelConfig(BaseModel):
    """Per-request resolved model credentials (never persisted in runtime)."""

    model_config = ConfigDict(populate_by_name=True)

    id: int | None = None
    provider_code: str = Field(default="default", alias="providerCode")
    protocol: str = "OPENAI_COMPATIBLE"
    base_url: str = Field(alias="baseUrl")
    model_name: str = Field(alias="modelName")
    api_key: str = Field(default="", alias="apiKey", repr=False)
    default_params: dict[str, Any] = Field(default_factory=dict, alias="defaultParams")


class RuntimeTemplateSlot(BaseModel):
    """Slot metadata for an authorized API template."""

    model_config = ConfigDict(populate_by_name=True)

    slot_key: str = Field(alias="slotKey")
    label: str
    value_type: str = Field(default="STRING", alias="valueType")
    required: bool = True
    ask_order: int = Field(default=10, alias="askOrder")
    extract_hint: str | None = Field(default=None, alias="extractHint")
    prompt_question: str | None = Field(default=None, alias="promptQuestion")
    validation: dict[str, Any] = Field(default_factory=dict)
    default_value: Any = Field(default=None, alias="defaultValue")
    sensitive: bool = False
    has_lookup: bool = Field(default=False, alias="hasLookup")
    widget_config: dict[str, Any] | None = Field(default=None, alias="widgetConfig")
    can_group_in_mini_form: bool = Field(default=True, alias="canGroupInMiniForm")


class RuntimeErrorRecoveryRule(BaseModel):
    """Error recovery rule allowing single-slot rollback on business errors (e.g. HTTP 409)."""

    model_config = ConfigDict(populate_by_name=True)

    http_status: int | None = Field(default=None, alias="httpStatus")
    biz_code: str | None = Field(default=None, alias="bizCode")
    message_regex: str | None = Field(default=None, alias="messageRegex")
    target_slot_key: str = Field(alias="targetSlotKey")
    retry_prompt: str = Field(alias="retryPrompt")


class RuntimeTemplateSpec(BaseModel):
    """Permission-filtered API template catalog entry exposed as Tool or Subgraph."""

    model_config = ConfigDict(populate_by_name=True)

    id: int
    template_code: str = Field(alias="templateCode")
    name: str
    target_system_code: str = Field(alias="targetSystemCode")
    intent_description: str = Field(alias="intentDescription")
    sample_utterances: list[str] = Field(default_factory=list, alias="sampleUtterances")
    collection_strategy: str = Field(default="ONE_BY_ONE", alias="collectionStrategy")
    risk_level: str = Field(default="READ", alias="riskLevel")
    confirm_required: bool = Field(default=False, alias="confirmRequired")
    confirm_prompt_template: str | None = Field(default=None, alias="confirmPromptTemplate")
    reply_mode: str = Field(default="LLM_SUMMARY", alias="replyMode")
    answer_prompt: str | None = Field(default=None, alias="answerPrompt")
    direct_reply_template: str | None = Field(default=None, alias="directReplyTemplate")
    exposure_mode: Literal["TOOL", "SUBGRAPH"] = Field(default="SUBGRAPH", alias="exposureMode")
    step_names: list[str] = Field(default_factory=list, alias="stepNames")
    slots: list[RuntimeTemplateSlot] = Field(default_factory=list)
    error_recovery_rules: list[RuntimeErrorRecoveryRule] = Field(
        default_factory=list,
        alias="errorRecoveryRules",
    )


class RuntimeKnowledgeBaseSpec(BaseModel):
    """Permission-filtered knowledge base catalog item."""

    model_config = ConfigDict(populate_by_name=True)

    id: int
    kb_code: str = Field(alias="kbCode")
    name: str
    description: str = ""


class RuntimeKnowledgeCitation(BaseModel):
    """Structured citation returned by RAG search and RAG QA."""

    model_config = ConfigDict(populate_by_name=True)

    index: int
    knowledge_base_id: int = Field(alias="knowledgeBaseId")
    knowledge_base_name: str = Field(alias="knowledgeBaseName")
    document_id: int = Field(alias="documentId")
    document_title: str = Field(alias="documentTitle")
    chunk_id: int = Field(alias="chunkId")
    chunk_index: int = Field(alias="chunkIndex")
    section_title: str | None = Field(default=None, alias="sectionTitle")
    snippet: str
    score: float


class RuntimeKbIngestRequest(BaseModel):
    """Document parsing, chunking, and embedding ingestion request."""

    model_config = ConfigDict(populate_by_name=True)

    knowledge_base_id: int = Field(alias="knowledgeBaseId")
    document_id: int = Field(alias="documentId")
    title: str
    file_name: str = Field(alias="fileName")
    mime_type: str = Field(default="text/plain", alias="mimeType")
    raw_text: str | None = Field(default=None, alias="rawText")
    file_content_base64: str | None = Field(default=None, alias="fileContentBase64", repr=False)
    chunk_size: int = Field(default=600, alias="chunkSize")
    chunk_overlap: int = Field(default=100, alias="chunkOverlap")
    embedding_model: RuntimeModelConfig | None = Field(default=None, alias="embeddingModel")


class RuntimeKbIngestResponse(BaseModel):
    """Result returned after document ingestion."""

    model_config = ConfigDict(populate_by_name=True)

    document_id: int = Field(alias="documentId")
    status: str
    chunk_count: int = Field(alias="chunkCount")
    embedding_dim: int | None = Field(default=None, alias="embeddingDim")
    error_message: str | None = Field(default=None, alias="errorMessage")


class RuntimeKbSearchRequest(BaseModel):
    """Permission-prefiltered hybrid knowledge retrieval request."""

    model_config = ConfigDict(populate_by_name=True)

    query: str = Field(min_length=1, max_length=1000)
    account_id: int = Field(alias="accountId")
    permissions: list[str] = Field(default_factory=list)
    knowledge_base_ids: list[int] = Field(default_factory=list, alias="knowledgeBaseIds")
    top_k: int = Field(default=5, ge=1, le=20, alias="topK")
    use_rerank: bool = Field(default=False, alias="useRerank")
    embedding_model: RuntimeModelConfig | None = Field(default=None, alias="embeddingModel")
    rerank_model: RuntimeModelConfig | None = Field(default=None, alias="rerankModel")


class RuntimeKbSearchResponse(BaseModel):
    """Hybrid retrieval result with structured citations."""

    model_config = ConfigDict(populate_by_name=True)

    query: str
    engine: str
    latency_ms: int = Field(alias="latencyMs")
    hits: list[RuntimeKnowledgeCitation] = Field(default_factory=list)


class RuntimeVisualWorkflowSpec(BaseModel):
    """Published visual workflow catalog item compiled dynamically into a LangGraph subgraph."""

    model_config = ConfigDict(populate_by_name=True)

    id: int
    workflow_code: str = Field(alias="workflowCode")
    name: str
    description: str = ""
    target_system_code: str = Field(default="AI", alias="targetSystemCode")
    exposure_mode: Literal["TOOL", "SUBGRAPH"] = Field(default="SUBGRAPH", alias="exposureMode")
    version: int = 1
    sample_utterances: list[str] = Field(default_factory=list, alias="sampleUtterances")
    dsl: dict[str, Any] = Field(default_factory=dict)


class RuntimeWorkflowDryRunRequest(BaseModel):
    """Sandbox dry-run payload for testing draft or published visual workflows."""

    model_config = ConfigDict(populate_by_name=True)

    workflow_id: int = Field(alias="workflowId")
    workflow_code: str = Field(alias="workflowCode")
    version: int = 0
    dsl: dict[str, Any]
    account_id: int = Field(alias="accountId")
    permissions: list[str] = Field(default_factory=list)
    user_query: str = Field(min_length=1, max_length=4000, alias="userQuery")
    inputs: dict[str, Any] = Field(default_factory=dict)
    execute_http: bool = Field(default=False, alias="executeHttp")
    bearer_token: str = Field(default="", alias="bearerToken", repr=False)
    primary_model: RuntimeModelConfig = Field(alias="primaryModel")
    fast_model: RuntimeModelConfig | None = Field(default=None, alias="fastModel")
    embedding_model: RuntimeModelConfig | None = Field(default=None, alias="embeddingModel")
    rerank_model: RuntimeModelConfig | None = Field(default=None, alias="rerankModel")
    available_workflows: list[RuntimeVisualWorkflowSpec] = Field(
        default_factory=list,
        alias="availableWorkflows",
    )


class RuntimeWorkflowDryRunNodeTrace(BaseModel):
    """Single node trace item returned by workflow dry-run."""

    model_config = ConfigDict(populate_by_name=True)

    node_id: str = Field(alias="nodeId")
    node_type: str = Field(alias="nodeType")
    label: str
    state: str
    latency_ms: int = Field(default=0, alias="latencyMs")
    output_preview: dict[str, Any] = Field(default_factory=dict, alias="outputPreview")
    error_message: str | None = Field(default=None, alias="errorMessage")


class RuntimeWorkflowDryRunResponse(BaseModel):
    """Sandbox dry-run execution response."""

    model_config = ConfigDict(populate_by_name=True)

    success: bool
    engine: str = "LANGGRAPH_DSL"
    interrupted: bool = False
    reply_text: str | None = Field(default=None, alias="replyText")
    interrupt_payload: dict[str, Any] | None = Field(default=None, alias="interruptPayload")
    node_traces: list[RuntimeWorkflowDryRunNodeTrace] = Field(
        default_factory=list,
        alias="nodeTraces",
    )
    citations: list[RuntimeKnowledgeCitation] = Field(default_factory=list)
    error_message: str | None = Field(default=None, alias="errorMessage")
    total_latency_ms: int = Field(default=0, alias="totalLatencyMs")


class RuntimeChatRequest(BaseModel):
    """Single chat turn payload submitted by baosys-ai-service."""

    model_config = ConfigDict(populate_by_name=True)

    session_uuid: str = Field(min_length=1, max_length=64, alias="sessionUuid")
    thread_id: str = Field(min_length=1, max_length=128, alias="threadId")
    conversation_id: int | None = Field(default=None, alias="conversationId")
    account_id: int = Field(alias="accountId")
    source_system_code: str = Field(default="AI", max_length=64, alias="sourceSystemCode")
    message: str = Field(min_length=1, max_length=4000)
    input_mode: str = Field(default="TEXT", alias="inputMode")
    permissions: list[str] = Field(default_factory=list)
    page_context: dict[str, Any] = Field(default_factory=dict, alias="pageContext")
    voice_reply: bool = Field(default=False, alias="voiceReply")
    bearer_token: str = Field(default="", alias="bearerToken", repr=False)
    primary_model: RuntimeModelConfig = Field(alias="primaryModel")
    fast_model: RuntimeModelConfig | None = Field(default=None, alias="fastModel")
    available_templates: list[RuntimeTemplateSpec] = Field(
        default_factory=list,
        alias="availableTemplates",
    )
    available_knowledge_bases: list[RuntimeKnowledgeBaseSpec] = Field(
        default_factory=list,
        alias="availableKnowledgeBases",
    )
    available_workflows: list[RuntimeVisualWorkflowSpec] = Field(
        default_factory=list,
        alias="availableWorkflows",
    )
    embedding_model: RuntimeModelConfig | None = Field(default=None, alias="embeddingModel")
    rerank_model: RuntimeModelConfig | None = Field(default=None, alias="rerankModel")


ResumeAction = Literal[
    "USER_REPLY",
    "SECURE_SLOT",
    "WIDGET_INPUT",
    "CONFIRM",
    "CANCEL",
    "EDIT_SLOT",
]


class RuntimeResumeRequest(BaseModel):
    """Resume payload submitted when an interrupted LangGraph subgraph receives user input."""

    model_config = ConfigDict(populate_by_name=True)

    session_uuid: str = Field(min_length=1, max_length=64, alias="sessionUuid")
    thread_id: str = Field(min_length=1, max_length=128, alias="threadId")
    conversation_id: int | None = Field(default=None, alias="conversationId")
    account_id: int = Field(alias="accountId")
    source_system_code: str = Field(default="AI", max_length=64, alias="sourceSystemCode")
    action: ResumeAction
    message: str | None = None
    slot_key: str | None = Field(default=None, alias="slotKey")
    vault_ticket: str | None = Field(default=None, alias="vaultTicket")
    values: dict[str, Any] = Field(default_factory=dict)
    sensitive_tickets: dict[str, str] = Field(default_factory=dict, alias="sensitiveTickets")
    permissions: list[str] = Field(default_factory=list)
    voice_reply: bool = Field(default=False, alias="voiceReply")
    bearer_token: str = Field(default="", alias="bearerToken", repr=False)
    primary_model: RuntimeModelConfig = Field(alias="primaryModel")
    fast_model: RuntimeModelConfig | None = Field(default=None, alias="fastModel")
    available_templates: list[RuntimeTemplateSpec] = Field(
        default_factory=list,
        alias="availableTemplates",
    )
    available_knowledge_bases: list[RuntimeKnowledgeBaseSpec] = Field(
        default_factory=list,
        alias="availableKnowledgeBases",
    )
    available_workflows: list[RuntimeVisualWorkflowSpec] = Field(
        default_factory=list,
        alias="availableWorkflows",
    )
    embedding_model: RuntimeModelConfig | None = Field(default=None, alias="embeddingModel")
    rerank_model: RuntimeModelConfig | None = Field(default=None, alias="rerankModel")


class RuntimeNodeTrace(BaseModel):
    """Execution trace item for a LangGraph node."""

    model_config = ConfigDict(populate_by_name=True)

    node_id: str = Field(alias="nodeId")
    label: str
    state: str = "done"
    route: str | None = None
    latency_ms: int = Field(default=0, alias="latencyMs")


class RuntimeChatTurnResponse(BaseModel):
    """Final turn summary returned both in synchronous JSON, resume, and SSE done event."""

    model_config = ConfigDict(populate_by_name=True)

    session_uuid: str = Field(alias="sessionUuid")
    thread_id: str = Field(alias="threadId")
    reply_text: str = Field(alias="replyText")
    route: str = "direct_chat"
    llm_model_used: str = Field(default="", alias="llmModelUsed")
    node_traces: list[RuntimeNodeTrace] = Field(default_factory=list, alias="nodeTraces")
    interrupted: bool = False
    active_template_id: int | None = Field(default=None, alias="activeTemplateId")
    active_workflow_id: int | None = Field(default=None, alias="activeWorkflowId")
    active_workflow_version: int | None = Field(default=None, alias="activeWorkflowVersion")
    workflow: dict[str, Any] | None = None
    executed: bool = False
    execution_success: bool | None = Field(default=None, alias="executionSuccess")
    execution_http_status: int | None = Field(default=None, alias="executionHttpStatus")
    extracted_data: Any = Field(default=None, alias="extractedData")
    audit_id: int | None = Field(default=None, alias="auditId")
    step_results: list[dict[str, Any]] = Field(default_factory=list, alias="stepResults")
    workflow_node_traces: list[RuntimeWorkflowDryRunNodeTrace] = Field(
        default_factory=list,
        alias="workflowNodeTraces",
    )
    router_meta: dict[str, Any] | None = Field(default=None, alias="routerMeta")
    citations: list[RuntimeKnowledgeCitation] = Field(default_factory=list)


class RuntimeHealthResponse(BaseModel):
    """Health check payload."""

    status: str = "UP"
    version: str = "0.5.0"
    checkpointer_backend: str = Field(alias="checkpointerBackend")
    checkpoint_schema: str = Field(alias="checkpointSchema")

    model_config = ConfigDict(populate_by_name=True)
