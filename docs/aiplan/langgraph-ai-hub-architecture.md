# BaoSys AI 智能中台 LangGraph 双核升级详细设计方案（方案 A）

> **架构路线**：Java 控制面与安全网关（`baosys-ai-service`） × Python LangGraph 执行引擎（`baosys-ai-runtime`） × PostgreSQL 17（`pgvector` + Checkpointer）  
> **核心目标**：在不破坏 BaoSys 现有两级权限模型、密码保险箱安全红线与单机轻量化部署基因的前提下，将 [baosys-ai](../modules/ai/README.md) 升级为**支持自由编排 DAG 工作流、权限隔离企业知识库（RAG）、多轮语音交互与动态 Subgraphs/Tools 调度**的企业级 AI 智能中台。

---

## 一、总体架构设计

### 1.1 为什么采用“控制面与执行面解耦”

随着业务演进，手写线性槽位状态机（`ChatWorkflowAppService`）已难以承载条件分支、循环、子工作流嵌套、知识库联动与断点恢复；同时 BaoSys 后端采用 **Java 25 + Spring Boot 4.2 + Jackson 3**，采用 **方案 A（Java 控制面 + Python LangGraph 执行面）** 具备四大优势：

1. **零框架兼容风险**：直接使用官方 `langgraph`、`langgraph-checkpoint-postgres` 及成熟的 Python 文档解析/向量检索生态，避开 Spring Boot 4 / Jackson 3 的第三方 Java AI 库兼容性陷阱。
2. **复用并加固既有安全护城河**：认证、OAuth 2.1 JWKS 验签、密钥 AES-256-GCM 加密、敏感密码内存保险箱、防 SSRF 白名单与调用审计全部牢牢留在 Java 控制面。
3. **单一数据底座，运维极简**：直接复用现有 **PostgreSQL 17**（升级镜像至 `pgvector/pgvector:pg17`），同时承担业务配置、知识库向量索引与 LangGraph 状态检查点，不引入 Milvus / Redis 等额外重中间件。
4. **前端平滑兼容**：保留现有 `baosys-ai-web`（`8082`）与 `ChatApi` 协议，`baosys-ai-ui` 及全平台悬浮助手 `<BaoAiAssistant />` 可无痛切换至真流式引擎。

### 1.2 系统总体架构图

```mermaid
flowchart TB
    User["用户浏览器 / 任意子系统悬浮助手 (语音 + 文字 + GenUI小组件)"]
    Nginx["Nginx 统一入口 (/baosys-ai/* · /api/baosys-ai/*)"]
    AiWeb["baosys-ai-web (WebFlux 网关 · 8082 · 入口权限 AI & CSRF)"]

    subgraph JavaCtrl["Java 控制面与安全网关: baosys-ai-service (Spring Boot 4.2 · 9092)"]
        VoiceSvc["语音管线 (ASR 识别 / TTS 合成)"]
        ChatFacade["对话门面 & 真流式 SSE 代理 (虚拟线程)"]
        MgmtApi["中台管理 API (模型 / 目标服务 / 模板 / 工作流 / 知识库 / 审计)"]
        Vault["SensitiveSlotVault (密码 AES-GCM 内存保险箱 · 票据化)"]
        SafeExec["受控内部执行器 (白名单防 SSRF · JWT 透传 · 脱敏审计)"]
    end

    subgraph PyRuntime["Python 执行面: baosys-ai-runtime (FastAPI + LangGraph · 9093 内网)"]
        MainGraph["顶层主图 (意图路由 · 上下文注入 · 流式汇总)"]
        DslCompiler["动态工作流编译器 (JSON DSL -> Subgraph/Tool LRU缓存)"]
        RagEngine["企业 RAG 引擎 (文档解析 · 切片 · 权限过滤混合检索 · Rerank)"]
        LlmAdapter["动态 LLM / Embedding / Rerank 客户端适配器"]
    end

    subgraph PG["PostgreSQL 17 (pgvector/pgvector:pg17)"]
        SchemaAi[("schema: ai (配置 · 工作流DSL · 知识库向量 · 会话 · 审计)")]
        SchemaRt[("schema: ai_runtime (LangGraph Checkpointer 断点状态)")]
    end

    TargetSys["各 BaoSys 业务子系统 (baosys-manager / 新业务子系统)"]
    ModelCloud["外部/本地大模型 (阿里云百炼 / DeepSeek / OpenAI / Ollama / vLLM)"]

    User --> Nginx --> AiWeb --> JavaCtrl
    User -. "密码旁路直传 (不经LLM/不落库)" .-> Vault
    ChatFacade -- "内网 HTTP/SSE + X-Internal-Token" --> MainGraph
    MgmtApi -- "触发文档解析 / DSL校验 / Dry-Run" --> PyRuntime
    MainGraph --> DslCompiler
    MainGraph --> RagEngine
    MainGraph --> LlmAdapter
    DslCompiler -- "回调受控HTTP执行 (携带Vault票据与用户JWT)" --> SafeExec
    SafeExec -- "解封密码并即焚 + 透传用户 Bearer JWT" --> TargetSys
    LlmAdapter --> ModelCloud
    JavaCtrl <--> SchemaAi
    PyRuntime <--> SchemaAi
    PyRuntime <--> SchemaRt
```

### 1.3 职责边界切分矩阵

| 职责维度 | `baosys-ai-service`（Java 控制面） | `baosys-ai-runtime`（Python 执行面） |
| :--- | :--- | :--- |
| **认证与权限** | 校验用户 JWT、`@PreAuthorize` 细粒度鉴权、计算用户可见的工作流/知识库清单 | **不直接接触外部公网与用户 Cookie**；仅校验内网 `X-Internal-Token`，按 Java 传入的上下文执行 |
| **密钥与密码安全** | 负责数据库 `api_key_ciphertext` 加解密、内存 `SensitiveSlotVault` 密码保险箱托管与即焚 | **绝不持久化任何 API Key 或用户密码**；运行时凭单次下发的模型配置与 `vault://` 票据工作 |
| **下游业务调用** | `TargetApiExecutor` 统一执行下游 REST 调用（SSRF 白名单、JWT 透传、审计落库） | HTTP 节点不直接发业务请求，统一回调 Java 受控执行器接口 |
| **AI 编排与状态图** | 管理工作流元数据、版本发布、会话摘要与对话消息归档 | 负责 LangGraph 主图路由、DSL 动态编译、Subgraph/Tool 调度、`interrupt/resume` 状态流转 |
| **知识库与文档** | 负责知识库 CRUD、权限配置、文件上传存储管理、任务状态查询 | 负责文档解析（PDF/DOCX/MD/TXT）、切片、向量化入库、混合检索与 Rerank |
| **语音 ASR / TTS** | 复用现有 `VoiceAppService`（通义千问 / OpenAI / 浏览器兜底） | 输出干净的流式文本分片与可选“播报优化文本”，驱动前端实时分句 TTS |

---

## 二、核心机制设计

### 2.1 LangGraph 主图拓扑与动态 Subgraphs / Tools 双模式注册

```mermaid
flowchart LR
    Entry(("START")) --> LoadCtx["1. ContextLoader (注入用户权限 · 页面上下文 · 可用工作流与知识库目录)"]
    LoadCtx --> Route{"2. TwoStageRouter (两级意图路由: 快捷指令/向量初筛 -> LLM精排)"}

    Route -- "闲聊 / 通用问答" --> DirectChat["DirectChatNode (主控LLM流式回答)"]
    Route -- "制度 / 文档问答" --> RagSub["RagSubgraph (权限过滤混合检索 -> Rerank -> 带溯源回答)"]
    Route -- "只读 / 单步工具" --> ToolLoop["ToolAgentNode (动态绑定当前用户有权的 Tools + ReAct循环)"]
    Route -- "多轮交互 / 写操作流程" --> SubDispatch["DynamicSubgraphDispatcher (按 workflowId+version 拉取编译缓存 Subgraph)"]

    SubDispatch -- "需要补参 / 小组件 / 二次确认" --> Interrupt(["interrupt() 挂起并推送 GenUI 事件"])
    Interrupt -. "用户输入 / 密码票据 / 确认后 Command(resume)" .-> SubDispatch

    DirectChat --> Synth["3. ResponseSynthesizer (统一输出润色 · 引用整理 · 语音播报适配)"]
    RagSub --> Synth
    ToolLoop --> Synth
    SubDispatch -- "子图执行完毕" --> Synth
    Synth --> Exit(("END"))
```

- **注册为 `Tool`**：无 `human_input` 中断节点、非高危写操作、一步自动跑完的只读或后台编排工作流；每次请求按当前用户权限动态绑定至 LLM。
- **注册为 `Subgraph`**：含槽位反问、GenUI 小组件、密码安全框或二次确认断点的工作流；动态编译为 `CompiledStateGraph` 并按 `(workflowId, version)` 缓存，挂起会话按版本号锁定以防热更新破坏断点恢复。

### 2.2 8 大核心可视化工作流节点（MVP）

`start`、`llm`、`knowledge_retrieval`、`condition`、`human_input`、`http_api`、`sub_workflow`、`end`。

### 2.3 安全红线与跨语言通信协议

1. **内网零信任**：`baosys-ai-runtime` 仅监听内网端口 `9093`，强制校验 `X-Internal-Token` 与 `X-Trace-Id`。
2. **State 与 Runtime Context 隔离**：`bearerToken`、`apiKey`、密码明文**绝不进入 LangGraph `State` 与 Checkpointer**，仅经 `config["configurable"]` 临时传入。
3. **密码保险箱票据化**：敏感槽位直传 Java `SensitiveSlotVault` 换取一次性票据 `vault://tk_xxx`，下游 HTTP 回调 Java 受控执行器时在内存瞬间解封并销毁。
4. **真流式 SSE 事件协议**：`status`、`node_event`、`citation`、`delta`、`interrupt`、`done`、`error`。

### 2.4 权限隔离企业知识库（RAG）

- 基于 PostgreSQL 17 `pgvector` + 全文检索 `tsvector` 双路召回 + RRF 融合 + 可选 `RERANK` 模型精排。
- 知识库与文档绑定 `visibility_scope`（`ALL_AI_USERS` / `PERMISSION_REQUIRED` / `OWNER_ONLY`）与 `required_permission`，检索 SQL 在计算向量相似度前执行严格权限前置过滤。

---

## 三、分阶段实施路线图

| 阶段 | 名称 | 核心交付 | 状态 |
| :--- | :--- | :--- | :--- |
| **Phase 1** | LangGraph 执行面底座与真流式链路贯通 | `baosys-ai-runtime` 骨架、Postgres Checkpointer（`ai_runtime` schema）、Flyway `V3`、Java `AiRuntimeClient` & `LangGraphChatGateway`、真流式 SSE 升级、前端流式消费 | 已完成 |
| **Phase 2** | 既有接口模板迁入 LangGraph 与保险箱票据化 | Java 受控回调执行器、`SensitiveSlotVault` 票据化、`ApiTemplateSubgraphFactory`、5 套演示模板回归与 `ChatWorkflowAppService` 瘦身 | 已完成 |
| **Phase 3** | 企业知识库（RAG）全链路构建 | `pgvector/pgvector:pg17`、Flyway `V4`、`EMBEDDING`/`RERANK` 模型支持、文档解析切片与权限过滤混合检索、`/knowledge` 前端页与引用溯源 | 已完成 |
| **Phase 4** | 可视化工作流编排 AI 中台 | Flyway `V5`、JSON DSL 动态编译器与 8 大核心节点、可视化 DAG 画布 `/workflows` 与 `/workflows/:id/editor`、不可变版本发布回滚与挂起会话版本锁定、沙箱 Dry-Run | 已完成 |
| **Phase 5** | 百级工作流路由、可观测性与生产 CI/CD 加固 | 两级意图路由网关（100+ 工作流粗排 Top-K 精排）、`ai_workflow_run/node_run` 脱敏轨迹持久化与画布一键回放排错、死循环/单节点/总超时护栏、`pgvector/pgvector:pg17` + `baosys-ai-runtime` 融入 `docker-compose.app.yml` / `Jenkinsfile` / `install-cicd.sh` 一键部署 | 已完成 |
