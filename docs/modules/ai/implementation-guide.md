# BaoSys AI 子系统（`baosys-ai`）落地全景与工程指南

> 本文基于仓库**当前已落地的真实代码、数据库迁移脚本（V1 ~ V5）与部署配置**整理，面向研发、架构与运维人员，帮助你从宏观架构到具体实现彻底看懂 BaoSys AI 智能中台。
>
> **相关文档导航**：[模块简介与快速上手](./README.md) · [全平台端口总览](../../ports.md) · [Python 执行面启动说明](../../../baosys-ai-runtime/README.md) · [LangGraph 升级设计方案](../../aiplan/langgraph-ai-hub-architecture.md) · [企业级双核解耦理念](../../aiplan/enterprise-ai-architecture.md) · [环境变量大全](../../environment-variables.md)

---

## 1. 一句话与一张图看懂全局架构

**一句话理解**：BaoSys AI 子系统采用 **“Java 控制面（管安全、配置、语音与业务执行） × Python LangGraph 执行面（管图编排、DAG 工作流与向量 RAG） × 单一 PostgreSQL 17 底座”** 的双核解耦架构。

- **安全不丢**：权限校验、API Key 加密、密码内存保险箱、防 SSRF 白名单与下游业务调用全部留在 Java 侧；Python 侧只管“思考与编排”，**绝不持久化任何密钥、用户 JWT 或密码明文**。
- **运维极简**：不引入 Milvus / Redis 等重中间件，一个 **PostgreSQL 17** 实例通过不同 Schema 同时承载业务表 + 知识库向量（`schema: ai`）以及 LangGraph 断点状态（`schema: ai_runtime`）。
- **边界纯粹**：采用单一执行链路，**所有对话编排、接口模板子图、可视化 DAG 工作流与 RAG 检索统一由 `baosys-ai-runtime` 执行**，Java 侧专注做控制面与安全网关，零重复维护。

### 1.1 系统落地架构全景图

```mermaid
flowchart TB
    subgraph Client["前端入口层 (Vue 3 + Arco Design)"]
        AiUI["baosys-ai-ui\n独立 AI 工作台与编排中心"]
        FloatUI["@baosys/common-ui/ai\n全平台悬浮助手 BaoAiAssistant"]
    end

    Nginx["Nginx 统一网关\n/baosys-ai/* 与 /api/baosys-ai/*\n(关闭 proxy_buffering 支持 SSE)"]
    AiWeb["baosys-ai-web (WebFlux · 8082)\n入口权限 AI · CSRF · SPA 宿主 · API 代理"]

    subgraph JavaCtrl["Java 控制面与安全网关: baosys-ai-service (Spring Boot · 9092)"]
        ChatCtrl["对话控制面门面 (LangGraphChatGateway)\n(同步 JSON + Servlet SSE 真流式代理)"]
        VoicePipe["双向语音管线\nASR 识别 / TTS 流式合成"]
        MgmtSvc["中台管理服务\n模型 · 目标服务 · 模板 · 工作流 · 知识库 · 审计"]
        Vault["SensitiveSlotVault\n密码 AES-256-GCM 内存保险箱 (10m TTL)"]
        SafeExec["受控内部执行器 (/internal/v1/executor/*)\n白名单防 SSRF · JWT 透传 · 解封即焚 · 脱敏审计"]
    end

    subgraph PyRuntime["Python 执行面: baosys-ai-runtime (FastAPI + LangGraph · 9093 内网)"]
        MainGraph["LangGraph 顶层主图\n两阶段意图路由 · 5 路智能分发"]
        TplSub["交互式接口模板子图\n槽位反问 · GenUI 小组件 · 断点确认"]
        DslComp["可视化 DAG 编译器\n8 种节点 · LRU 缓存 · 步数/超时护栏"]
        RagSvc["企业 RAG 引擎\n多格式解析 · 切块 · 权限过滤混合检索 · Rerank"]
        LlmCli["动态 LLM / Embedding / Rerank 客户端\n(密钥按次传入，用完即弃)"]
    end

    subgraph PG["PostgreSQL 17 单一数据底座"]
        SchemaAi[("schema: ai\n14 张业务表 + pgvector / FTS 索引")]
        SchemaRt[("schema: ai_runtime\nLangGraph Checkpointer 断点状态")]
    end

    ModelCloud["外部 / 本地大模型\n阿里云百炼 · DeepSeek · OpenAI · Ollama / vLLM"]
    TargetBiz["下游 BaoSys 业务子系统\nbaosys-manager / 任意业务系统"]

    AiUI --> Nginx
    FloatUI --> Nginx
    Nginx --> AiWeb
    AiWeb --> ChatCtrl
    AiWeb --> VoicePipe
    AiWeb --> MgmtSvc
    AiUI -. "密码旁路直传 (不经 LLM / 不落库)" .-> Vault
    FloatUI -. "密码旁路直传" .-> Vault
    ChatCtrl -- "内网 HTTP/SSE + X-Internal-Token" --> MainGraph
    MgmtSvc -- "文档入库 / 检索 / 工作流 Dry-Run" --> PyRuntime
    MainGraph --> TplSub
    MainGraph --> DslComp
    MainGraph --> RagSvc
    MainGraph --> LlmCli
    TplSub -- "回调执行 (票据 + 用户 JWT)" --> SafeExec
    DslComp -- "回调执行 (票据 + 用户 JWT)" --> SafeExec
    Vault -. "解封密码并即焚" .-> SafeExec
    SafeExec -- "透传 Bearer JWT" --> TargetBiz
    LlmCli --> ModelCloud
    VoicePipe --> ModelCloud
    JavaCtrl <--> SchemaAi
    RagSvc <--> SchemaAi
    MainGraph <--> SchemaRt
```

### 1.2 仓库模块组成速览

> 各模块本地与生产容器端口统一维护于 **[本地开发与部署端口总览](../../ports.md)**。

| 模块目录 | 技术栈 | 核心定位与职责 |
| :--- | :--- | :--- |
| [baosys-ai/baosys-ai-api](../../../baosys-ai/baosys-ai-api) | 纯 Java（零 Web 依赖） | 定义全部 REST 接口契约（8 个 `*Api`）、请求/响应 DTO 与枚举 |
| [baosys-ai/baosys-ai-service](../../../baosys-ai/baosys-ai-service) | Java 25 + Spring Boot MVC + Flyway | **AI 控制面与安全网关**：模型/服务/模板/工作流/知识库/审计管理、语音 ASR/TTS、密码保险箱、会话管理与流式代理、受控下游执行器 |
| [baosys-ai-web](../../../baosys-ai-web) | Spring WebFlux Gateway | **Web 网关与 SPA 宿主**：强制校验 `AI` 系统入口权限、CSRF 防护、托管 `baosys-ai-ui` 静态产物并代理 `/api/baosys-ai/*` |
| [baosys-ai-ui](../../../baosys-ai-ui) | Vue 3 + TypeScript + Arco Design | **AI 管理工作台**：智能对话台、模型中心、目标服务、可视化工作流画布、接口模板 4-Tab 编排器、知识库管理、调用审计 |
| [baosys-common-ui/src/ai](../../../baosys-common-ui/src/ai) | Vue 3 公共组件包 | **全平台悬浮助手**：`<BaoAiAssistant />` 及 GenUI 卡片组件，零侵入嵌入 `baosys-manager` 等任意子系统右下角 |
| [baosys-ai-runtime](../../../baosys-ai-runtime) | Python 3.12 + FastAPI + LangGraph | **LangGraph 执行面**：顶层主图、两阶段路由、模板子图、DAG 工作流编译器、RAG 文档解析与混合检索、PG Checkpointer |

---

## 2. Java 控制面 × Python 执行面职责分工

系统采用**单一执行链路**，Java 与 Python 各司其职、互不越界：

```mermaid
flowchart LR
    Req["前端请求 (对话 / 语音 / 小组件 / 知识库 / 工作流调试)"]

    JavaRole["Java 控制面 (baosys-ai-service · 9092)\n• 鉴权与权限前置裁剪 (过滤无权模板/工作流/KB)\n• 模型/模板/工作流/知识库配置 CRUD 与加密存库\n• 密码内存保险箱 (签发 vault://tk_xxx 匿名票据)\n• 语音 ASR / TTS 管线与对话消息持久化\n• 受控下游 HTTP 执行器 (防 SSRF + JWT 透传 + 审计)"]

    PyRole["Python LangGraph 执行面 (baosys-ai-runtime · 9093)\n• 顶层主图 + 两阶段意图路由 (支持百级工作流)\n• 交互式接口模板子图 (反问 / 小组件 / 断点确认)\n• 可视化 DAG 工作流动态编译与护栏执行\n• RAG 富文档解析 / 切块 / pgvector 混合检索 / Rerank\n• Checkpointer 断点持久化 (绝不存密钥、JWT 与密码)"]

    Req --> JavaRole
    JavaRole -- "内网 HTTP/SSE\n(X-Internal-Token + 运行时按次配置)" --> PyRole
    PyRole -- "受控业务回调\n(/internal/v1/executor/* + 票据 + JWT)" --> JavaRole
```

| 职责维度 | Java 控制面 (`baosys-ai-service`) | Python 执行面 (`baosys-ai-runtime`) |
| :--- | :--- | :--- |
| **安全与凭据** | 保管加密 API Key、密码保险箱明文、用户 JWT 校验 | 零凭据落盘，仅在单次调用内存态接收路由配置 |
| **大模型 / 推理** | 模型连通性测试、云端 ASR / TTS 语音识别与合成 | 全部 LLM 流式对话、意图分类、Embedding 与 Rerank 调用 |
| **工作流与编排** | 草稿保存、静态 DSL 校验、不可变版本发布与回滚 | 动态编译 LangGraph 主图/子图与 8 节点 DAG 工作流 |
| **企业知识库** | 知识库 CRUD、权限校验、原始文件安全落盘 | PDF/DOCX/MD 解析、切块、向量化入库与 RRF 混合检索 |
| **下游业务调用** | 白名单防 SSRF、解封密码票据即焚、透传 JWT、脱敏审计 | 严禁直连下游业务系统，统一回调 Java 受控执行器 |

---

## 3. 核心链路拆解：一次对话是如何跑通的？

### 3.1 端到端全链路时序图（以“语音创建账户”为例）

下面这张时序图浓缩了 BaoSys AI 最具特色的 **“语音 + 流式 LangGraph + 密码旁路直传 + 断点恢复 + 身份透传执行 + 脱敏审计”** 完整闭环：

```mermaid
sequenceDiagram
    autonumber
    actor User as 用户 (悬浮助手 / AI工作台)
    participant Web as baosys-ai-web (8082)
    participant Java as baosys-ai-service (9092)
    participant Vault as SensitiveSlotVault (内存保险箱)
    participant Py as baosys-ai-runtime (9093)
    participant LLM as 大模型 (通义/DeepSeek/OpenAI)
    participant Biz as 下游业务系统 (如 baosys-manager)

    User->>Web: 1. 语音说话“帮我建个测试账号 demo_ops” (16kHz WAV)
    Web->>Java: POST /api/baosys-ai/v1/voice/asr (校验 AI 入口与 CSRF)
    Java->>LLM: 调用 ASR 模型转文字
    LLM-->>Java: “帮我建个测试账号 demo_ops”
    Java-->>User: 返回识别文本，自动触发流式对话

    User->>Web: 2. POST /api/baosys-ai/v1/chat/turns/stream (SSE)
    Web->>Java: 转发并附带当前用户 Bearer JWT
    Java->>Java: 按用户 JWT 权限过滤可见模板、工作流与知识库
    Java->>Py: POST /runtime/v1/chat/stream (X-Internal-Token + 运行时配置)
    Py->>LLM: 两阶段意图路由 + 提取已有槽位 (username=demo_ops)
    Py->>Py: 发现 password 为敏感槽位，触发 interrupt() 挂起图状态到 ai_runtime
    Py-->>Java: SSE 返回 pendingWidget (PASSWORD 安全密码框)
    Java-->>User: 弹出原生密码输入框 + 语音播报“请输入初始密码”

    Note over User,Vault: 安全红线：密码明文绝不发给 Python，也绝不经过大模型！
    User->>Java: 3. POST /v1/chat/turns/{uuid}/secure-slot (提交密码明文)
    Java->>Vault: AES-256-GCM 加密暂存内存 (10min TTL)，签发 vault://tk_xxx
    Java->>Py: POST /runtime/v1/chat/resume (仅传票据 vault://tk_xxx)
    Py->>Py: 槽位已齐全，因高危写操作再次 interrupt() 弹出确认卡
    Py-->>Java: 返回执行摘要确认卡 (密码已掩码)
    Java-->>User: 展示“即将创建 demo_ops，确认执行吗？”

    User->>Java: 4. POST /v1/chat/turns/{uuid}/confirm (点击确认)
    Java->>Py: POST /runtime/v1/chat/resume (confirmed=true)
    Py->>Java: POST /internal/v1/executor/template-steps (携带票据 + X-User-Authorization)
    Java->>Vault: 校验归属并解封票据明文
    Java->>Biz: 按目标服务白名单组装 HTTP 请求 + 透传用户 Bearer JWT
    Biz-->>Java: 返回 200 Created
    Java->>Vault: 立即焚毁密码票据 + 写入脱敏审计 ai_invocation_audit
    Java-->>Py: 返回脱敏后的业务执行结果
    Py->>LLM: 汇总润色自然语言回复
    Py-->>Java: 结束图执行并返回最终回复
    Java-->>User: 展示结果并分句调用 /v1/voice/tts/stream 语音播报
```

### 3.2 LangGraph 顶层主图（`MainGraph`）与五路路由

Python 侧的顶层状态图定义在 [main_graph.py](../../../baosys-ai-runtime/app/graphs/main_graph.py#L604-L644)，核心执行拓扑如下：

```mermaid
flowchart TD
    Start((START)) --> Ctx["context_loader\n加载页面上下文与来源子系统"]
    Ctx --> Router["intent_router\n两阶段意图路由器"]

    Router -- "1. 普通问答/闲聊" --> Direct["direct_chat\n流式调用 LLM 直接回复"]
    Router -- "2. 知识库问答" --> Rag["rag_qa\n权限过滤混合检索 + 溯源引用回答"]
    Router -- "3. 只读/无参接口模板" --> Tool["tool_agent\n回调 Java 执行只读接口 + 汇总"]
    Router -- "4. 多轮交互接口模板" --> TplSub["subgraph_dispatch\n编译并进入接口模板子图\n(反问 / 小组件 / 密码箱 / 确认 / 回退)"]
    Router -- "5. 已发布可视化 DAG 工作流" --> VisualSub["visual_workflow_dispatch\n编译并进入可视化工作流子图\n(8 种节点 DAG 图执行)"]

    Direct --> Synth["response_synthesizer\n整理最终回复与执行元数据"]
    Rag --> Synth
    Tool --> Synth
    TplSub --> Synth
    VisualSub --> Synth
    Synth --> EndNode((END))
```

**两阶段意图路由（[two_stage_router.py](../../../baosys-ai-runtime/app/graphs/two_stage_router.py)）是如何防止候选过多变慢的？**
- 当当前用户有权限看到的“可视化工作流 + 接口模板”总数超过阈值（默认 `AI_RUNTIME_ROUTER_SHORTLIST_THRESHOLD=12`）时：
  - **Stage 1（毫秒级本地初筛）**：基于中英文分词、中文双字（Bigram）重合度、示例话术精确/子串命中、以及“当前所在子系统亲和度加分”，迅速把上百个候选压缩为 **Top-K（默认 8 个）**；
  - **Stage 2（轻量 LLM 精排）**：仅把这 Top-8 候选连同知识库列表发给模型做精准分类，既省 Token 又降低首字延迟。

---

## 4. 六大已落地核心能力详解

### 4.1 模型中心与多协议适配

支持在前端 **「模型中心」** 动态增删改查、设默认模型、一键测试连通性与试听音色，无需重启服务。

- **5 种模型能力类型（[ModelType.java](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/payloads/ModelType.java)）**：
  - `LLM`（大语言模型对话/推理）、`ASR`（语音识别）、`TTS`（语音合成）、`EMBEDDING`（向量化）、`RERANK`（检索重排）。
- **6 种接入协议（[ModelProtocol.java](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/payloads/ModelProtocol.java)）**：
  - `OPENAI_COMPATIBLE`（兼容通义千问 / DeepSeek / OpenAI / Ollama / vLLM 等通用 OpenAI 协议）
  - `DASHSCOPE_CHAT_AUDIO`（阿里云百炼 `qwen3-asr-flash`）
  - `DASHSCOPE_QWEN_TTS`（阿里云百炼 `qwen3-tts-flash`）
  - `OPENAI_WHISPER`（OpenAI Whisper 语音识别）
  - `OPENAI_AUDIO_SPEECH`（OpenAI Audio Speech 语音合成）
  - `BROWSER_WEB_SPEECH`（浏览器原生语音兜底）
- **三级路由优先级**：`接口模板/知识库指定模型` > `对话请求临时指定模型` > `全局默认模型`（按 `model_type` 唯一索引保证每种类型最多 1 个默认）。
- **密钥零泄露**：API Key 经 `AesGcmCryptoService` 使用 `AI_CRYPTO_MASTER_KEY` 加密存储于 `ai_model_provider.api_key_ciphertext`，前端仅回显脱敏掩码 `api_key_mask`；下发给 Python 执行面时仅放在 LangGraph `RunnableConfig["configurable"]` 内存中，不写入任何持久化状态。

### 4.2 接口模板（`ApiTemplate`）与 12 种 GenUI 小组件

适合把单个或多个后台 REST 接口快速包装成**确定性多轮对话工作流**，零代码接入任意子系统：

- **4-Tab 可视化编排器（[TemplateEditorDrawer.vue](../../../baosys-ai-ui/src/views/template/TemplateEditorDrawer.vue)）**：
  1. **基础与意图**：模板编码、目标子系统、意图描述、触发示例语句、所需业务权限编码；
  2. **REST 接口与多步编排**：支持单接口或多步顺序编排（`workflow_steps_json`），使用 `{{slotKey}}` 安全占位符拼装 Path/Query/Header/Body，并通过 `outputMappings` 把上一步 JSON 响应提取给下一步；
  3. **槽位与小组件**：定义采集顺序（`ask_order`）、反问话术、校验规则、联动查询（Lookup 候选消歧）以及对话辅助输入小组件；
  4. **确认、回退与沙箱调试**：配置高危二次确认摘要、业务错误码自动回退（如 409 冲突仅重问冲突槽位）、JSONPath 结果提取与在线 Dry-Run 调试。
- **内置一键导入 5 套 Manager 演示模板**（[managerTemplatePresets.ts](../../../baosys-ai-ui/src/constants/managerTemplatePresets.ts)）：查询用户、动态权限树创建账户、查询在线会话、联动踢下线、微表单建号并核验详情 2 步工作流。

**已落地的 12 种 GenUI 槽位小组件（[SlotWidgetType.java](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/payloads/SlotWidgetType.java)）**：

| 组件类型 | 典型场景 | 说明 |
| :--- | :--- | :--- |
| `AUTO` | 通用字段 | 按数据类型、敏感标记及枚举校验自动推断最合适组件 |
| `TEXT` / `NUMBER` | 账号名、数量、编码 | 标准文本或数值精修输入 |
| `PASSWORD` | 初始密码、密钥 | **独立安全加密通道**，直入 Java 内存保险箱，不经 LLM |
| `SWITCH` | 是否启用、布尔开关 | 二元切换开关 |
| `RADIO` / `SELECT` | 单选枚举、状态筛选 | 单选胶囊或下拉选择，支持静态选项与动态 REST 拉取 |
| `MULTI_SELECT` / `CHECKBOX_GROUP` | 标签多选、角色多选 | 多选下拉或复选框组 |
| `TREE_SELECT` | 分组权限树、部门树 | 支持配置动态 REST 数据源，实时按用户 JWT 拉取树形选项 |
| `DATE` / `DATE_TIME` | 生效日期、查询区间 | 日期或日期时间选择器 |

### 4.3 可视化 DAG 工作流引擎（`VisualWorkflow`）

当业务需要**条件分支、知识库联动、多节点编排、子流复用**时，使用可视化 DAG 工作流（前端编排画布：[WorkflowEditorView.vue](../../../baosys-ai-ui/src/views/workflow/WorkflowEditorView.vue)，后端编译器：[compiler.py](../../../baosys-ai-runtime/app/dsl/compiler.py)）。

```mermaid
flowchart LR
    Draft["1. 画布编辑草稿\nai_workflow.draft_dsl_json"]
    Val["2. 静态校验\nWorkflowDslValidator\n(环路/起止节点/字段合法性)"]
    Pub["3. 发布不可变快照\nai_workflow_version (v1, v2...)\n支持一键回滚"]
    Compile["4. 动态编译 + LRU 缓存\nDslWorkflowCompiler\nkey=(id, version, dsl_hash)\n最多缓存 128 个编译图"]
    Run["5. 护栏保护执行\n防死循环 ≤ 30 步\n单节点超时 ≤ 45s\n嵌套深度 ≤ 3 层"]
    Trace["6. 节点级运行轨迹\nai_workflow_run\nai_workflow_node_run"]

    Draft --> Val --> Pub --> Compile --> Run --> Trace
```

> **版本锁定特性**：如果某个用户会话在 v1 版本工作流中途挂起等待确认，此时管理员发布了 v2 版本，已挂起的会话会锁定其启动时的 `active_workflow_version = 1` 继续执行完成，避免断点状态错位。

**已落地的 8 种核心 DAG 节点清单**：

| 节点类型 (`type`) | 名称 | 核心能力 |
| :--- | :--- | :--- |
| `start` | 开始节点 | 唯一入口，注入 `userQuery`、`pageContext` 与初始 `inputs` |
| `llm` | 大模型节点 | 支持 Prompt 模板变量渲染（`{{nodeId.field}}`）、结构化 JSON 输出与模型调用 |
| `knowledge_retrieval` | 知识库检索节点 | 按当前用户权限检索指定知识库，输出命中的引用片段与溯源信息 |
| `condition` | 条件分支节点 | 基于表达式引擎（[expressions.py](../../../baosys-ai-runtime/app/dsl/expressions.py)）对上游节点输出求值，路由至不同下游边 |
| `human_input` | 人工交互节点 | 触发 LangGraph `interrupt()` 挂起图状态，向前端下发表单/密码/确认卡，等待用户提交后无缝恢复 |
| `http_api` | 受控 HTTP 节点 | 携带用户 JWT 与保险箱票据回调 Java `/internal/v1/executor/http`，严格走目标服务白名单与审计 |
| `sub_workflow` | 子工作流节点 | 复用已发布的其他有权限工作流（强制校验最大嵌套深度 `MAX_NESTING_DEPTH=3` 防止无限递归） |
| `end` | 结束节点 | 汇总最终回复文本与结构化输出，结束子图并返回主图 |

### 4.4 企业知识库与权限隔离 RAG

知识库采用 **“Java 管元数据与文件落盘 + Python 管解析/切块/向量化/混合检索 + PostgreSQL 管存储”** 的协作模式：

```mermaid
flowchart TB
    subgraph Ingest["文档入库流水线 (POST /v1/knowledge-bases/{id}/documents/upload 或 /text)"]
        Up["1. 上传文件 / 纯文本\n支持 MD · TXT · HTML · JSON · CSV · PDF · DOCX (≤15MB)"]
        SaveJava["2. Java 写元数据 ai_kb_document\n原文件存盘 AI_KB_STORAGE_DIR"]
        ParsePy["3. Python 解析与切块\npypdf / python-docx 解析 + 按 chunk_size/overlap 切分"]
        EmbPy["4. 调用 Embedding 模型向量化\n(未配模型时仍写入文本供全文检索)"]
        StorePg["5. 写入 ai_kb_chunk\n自动探测 pgvector 写 embedding_vec\n同步生成 TSVECTOR 全文索引"]
        Up --> SaveJava --> ParsePy --> EmbPy --> StorePg
    end

    subgraph Search["权限隔离混合检索流水线 (POST /v1/knowledge-bases/search 或主图 rag_qa)"]
        AuthFilter["1. 权限前置过滤 (绝对红线)\n仅检索用户可见知识库与文档\nALL_AI_USERS / OWNER_ONLY / PERMISSION_REQUIRED"]
        Hybrid["2. 双路混合召回 + RRF 融合\n向量余弦相似度 (pgvector / JSONB) + PG 全文检索 (TSVECTOR)"]
        Rerank["3. 可选 Rerank 模型重排\n精排 Top-K 高相关片段"]
        Cite["4. 输出带溯源引用的回答\n附带知识库名、文档标题、章节与片段得分"]
        AuthFilter --> Hybrid --> Rerank --> Cite
    end
```

> **平滑降级保障**：在 Flyway 迁移脚本 [V4__knowledge_base_pgvector.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V4__knowledge_base_pgvector.sql#L71-L81) 中，系统会自动探测 PostgreSQL 是否安装了 `pgvector` 扩展。如果使用 `pgvector/pgvector:pg17` 镜像则自动启用原生 `vector` 列；若是普通 PostgreSQL 17 镜像，则自动回退到 `JSONB` 向量 + `TSVECTOR` 全文混合检索，绝不导致启动失败。

### 4.5 双向语音管线（ASR + TTS）

- **前端录音（[useVoiceRecorder.ts](../../../baosys-ai-ui/src/composables/useVoiceRecorder.ts) / [voice.ts](../../../baosys-common-ui/src/ai/voice.ts)）**：直接利用浏览器原生 `AudioContext` 采集 PCM 并实时封装为标准 **16kHz 单声道 WAV** 上传，无需服务器安装 FFmpeg。
- **后端语音服务（[VoiceAppService.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/app/services/VoiceAppService.java)）**：
  - `GET /v1/voice/capabilities`：告知前端当前是否配置了云端 ASR / TTS 模型；
  - `POST /v1/voice/asr`：支持通义千问 `qwen3-asr-flash` 与 OpenAI Whisper；
  - `POST /v1/voice/tts` 与 `POST /v1/voice/tts/stream`：使用 `VoiceTextSanitizer` 自动清洗 Markdown 符号与代码块，按句切分并流式合成音频块，前端 `useVoicePlayer` 队列平滑播放。
- **零配置兜底**：未配置云端语音模型时，前端自动平滑切换为浏览器原生 `SpeechRecognition` / `speechSynthesis`。

### 4.6 前端工作台与全平台悬浮助手

- **独立工作台（[baosys-ai-ui/src/router/index.ts](../../../baosys-ai-ui/src/router/index.ts)）** 提供 7 大功能视图，全部按权限动态渲染菜单：

| 路由路径 | 页面名称 | 视图组件 | 所需权限 |
| :--- | :--- | :--- | :--- |
| `/chat` | 智能对话工作台 | `views/chat/ChatWorkbenchView.vue` | `AI:chat:use` |
| `/models` | 模型中心 | `views/model/ModelManagementView.vue` | `AI:model:list` |
| `/services` | 目标服务白名单 | `views/service/TargetServiceManagementView.vue` | `AI:service:list` |
| `/workflows` & `/workflows/:id/editor` | 可视化工作流 & 画布编辑器 | `views/workflow/WorkflowListView.vue` / `WorkflowEditorView.vue` | `AI:workflow:list` |
| `/templates` | 接口模板管理 | `views/template/TemplateManagementView.vue` | `AI:template:list` |
| `/knowledge` | 企业知识库管理 | `views/knowledge/KnowledgeBaseView.vue` | `AI:kb:list` |
| `/audits` | 调用审计日志 | `views/audit/AuditLogView.vue` | `AI:audit:list` |

- **全平台共享悬浮助手（[baosys-common-ui/src/ai](../../../baosys-common-ui/src/ai)）**：
  - 核心组件：`BaoAiAssistant.vue`（悬浮球与侧边对话抽屉）、`WorkflowWidgetCard.vue`（渲染 12 种小组件）、`WorkflowConfirmCard.vue`（高危执行确认与单字段修改回退）、`WorkflowStepTimeline.vue`（多步执行与节点耗时时间线）。
  - 集成在公共布局 `RoutedAdminLayout` 中，只要用户持有 `AI` 与 `AI:chat:use` 权限，在 `baosys-manager` 或任意新建业务子系统页面右下角均自动显示，并静默注入当前页面上下文。

---

## 5. 五道安全防线：为什么 AI 不会成为越权后门？

```mermaid
flowchart LR
    L1["防线 1: 网关入口\nbaosys-ai-web (8082)\n强制校验 AI 系统权限\n与 CSRF Token"]
    L2["防线 2: 两级 RBAC + OBO\n前置过滤无权模板/工作流/KB\n下游原样透传用户 Bearer JWT"]
    L3["防线 3: 密码内存保险箱\nAES-256-GCM 内存暂存 (10m)\nvault://tk_xxx 票据化\n不经 LLM · 不落库 · 即焚"]
    L4["防线 4: 内网零信任与 SSRF\n9093 仅监听内网\n双向 X-Internal-Token\n目标服务白名单强制校验"]
    L5["防线 5: 脱敏审计与护栏\n全量落库脱敏入参/TraceId\n最大步数/超时/嵌套防爆"]

    L1 --> L2 --> L3 --> L4 --> L5
```

1. **细粒度权限体系（定义于 [baosys-systems.yml](../../../baosys-systems.yml#L26-L68)）**：共 **1 个入口权限 + 20 个功能权限**：
   - 系统入口：`AI`
   - 对话与语音：`AI:chat:use`
   - 模型中心：`AI:model:list`、`AI:model:manage`
   - 目标服务：`AI:service:list`、`AI:service:manage`
   - 接口模板：`AI:template:list`、`create`、`update`、`delete`、`test`
   - 知识库：`AI:kb:list`、`AI:kb:manage`、`AI:kb:search`
   - 可视化工作流：`AI:workflow:list`、`create`、`update`、`publish`、`delete`、`test`
   - 调用审计：`AI:audit:list`
2. **敏感密码保险箱（[SensitiveSlotVault.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/infra/workflow/SensitiveSlotVault.java)）**：
   - 密码明文仅通过 `POST /v1/chat/turns/{sessionUuid}/secure-slot` 进入 Java 内存，以 AES-256-GCM 加密暂存（默认 TTL 600 秒）；
   - LangGraph 仅拿到匿名票据 `vault://tk_<uuid>`，回调执行时由 Java 校验 `accountId` 与 `sessionUuid` 归属后解封，业务执行完毕或取消会话时立即清空焚毁。
3. **Python 执行面零密钥持久化**：`MainGraphState` 与 `DslGraphState` 严禁存放 `apiKey`、`bearerToken`、原始密码等敏感信息，仅通过内存态 `RunnableConfig["configurable"]` 在单次调用生命周期内传递。

---

## 6. 数据库全景设计（PostgreSQL 17，Flyway V1 ~ V5）

AI 子系统使用独立数据库 Schema 隔离，不与 `baosys-manager` 混表：
- **`schema: ai`**（由 Java Flyway 自动迁移，历史表 `flyway_schema_history_ai`）：存放全部 14 张业务配置、知识库向量、工作流版本与审计表；
- **`schema: ai_runtime`**（由 V3 建 Schema，Python `AsyncPostgresSaver` 自动建表）：专门存放 LangGraph 会话断点检查点（Checkpointer）。

### 6.1 核心实体关系图（ER Diagram）

```mermaid
erDiagram
    ai_model_provider ||--o{ ai_api_template : "可选指定 LLM/TTS"
    ai_model_provider ||--o{ ai_knowledge_base : "可选指定 Embedding/Rerank"
    ai_target_service ||--o{ ai_api_template : "白名单目标服务"

    ai_api_template ||--o{ ai_api_template_slot : "包含槽位与小组件"
    ai_api_template ||--o{ ai_conversation : "当前激活模板"
    ai_api_template ||--o{ ai_invocation_audit : "接口调用审计"

    ai_conversation ||--o{ ai_message : "包含消息记录"
    ai_conversation ||--o{ ai_invocation_audit : "关联审计"
    ai_conversation ||--o{ ai_workflow_run : "关联工作流运行"

    ai_knowledge_base ||--o{ ai_kb_document : "包含文档"
    ai_kb_document ||--o{ ai_kb_chunk : "切分向量块"

    ai_workflow ||--o{ ai_workflow_version : "不可变发布版本"
    ai_workflow ||--o{ ai_workflow_run : "执行记录"
    ai_workflow_run ||--o{ ai_workflow_node_run : "节点级轨迹"
```

### 6.2 Flyway 演进与 14 张表职责速查

| 迁移版本 | 涉及表 / Schema | 核心职责说明 |
| :--- | :--- | :--- |
| [V1__init_ai.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V1__init_ai.sql) | `ai_model_provider` | 模型供应商配置（5 类模型、AES-GCM 密文密钥、每类唯一默认索引） |
| V1 | `ai_target_service` | 下游可调用目标服务白名单（防 SSRF、超时与认证模式） |
| V1 | `ai_api_template` | 接口模板定义（意图描述、HTTP 模板、确认与回退规则、回复模式） |
| V1 | `ai_api_template_slot` | 模板槽位定义（采集顺序、校验规则、敏感标记、联动 Lookup 配置） |
| V1 | `ai_conversation` | 用户会话表（`session_uuid`、状态、激活模板、挂起态视图快照 JSON） |
| V1 | `ai_message` | 对话消息明细（角色、输入方式 TEXT/VOICE、内容、扩展元数据） |
| V1 | `ai_invocation_audit` | 下游 REST 调用脱敏审计日志（TraceId、耗时、HTTP 状态、Token 统计） |
| [V2__workflow_widgets_and_steps.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V2__workflow_widgets_and_steps.sql) | 扩展 `ai_api_template` / `slot` | 增加 `workflow_steps_json`（多步 REST 编排）与 `widget_config_json`（小组件配置） |
| [V3__langgraph_runtime_support.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V3__langgraph_runtime_support.sql) | `schema: ai_runtime` + 扩展 `ai_conversation` | 创建 Checkpointer 专用 Schema；会话表新增 `engine_type`、`thread_id`、`active_workflow_id/version` |
| [V4__knowledge_base_pgvector.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V4__knowledge_base_pgvector.sql) | `ai_knowledge_base`、`ai_kb_document`、`ai_kb_chunk` | 知识库元数据与权限范围、上传文档状态、文档切片（含 `TSVECTOR` 与自动探测的 `pgvector` 列） |
| [V5__visual_workflow_dsl.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V5__visual_workflow_dsl.sql) | `ai_workflow`、`ai_workflow_version`、`ai_workflow_run`、`ai_workflow_node_run` | 可视化工作流草稿、不可变发布版本快照、运行记录与每个节点的脱敏输入/输出/耗时轨迹 |

---

## 7. API 接口地图

### 7.1 Java 控制面外部接口（统一经 `baosys-ai-web` 挂载于 `/api/baosys-ai`）

| 业务域 | 路径前缀 | 关键端点 |
| :--- | :--- | :--- |
| **智能对话** | `/v1/chat` | `GET /sessions`、`GET/DELETE /sessions/{uuid}`、`POST /turns`（同步）、`POST /turns/stream`（**SSE 真流式**）、`POST /turns/{uuid}/secure-slot`（密码直传）、`POST /turns/{uuid}/widget-input`、`POST /turns/{uuid}/edit-slot/{key}`、`POST /turns/{uuid}/confirm`、`POST /turns/{uuid}/cancel` |
| **双向语音** | `/v1/voice` | `GET /capabilities`、`POST /asr`（音频上传识别）、`POST /tts`（音频合成）、`POST /tts/stream`（分句 SSE 流式合成） |
| **模型中心** | `/v1/models` | `GET/POST /`、`GET/PUT/DELETE /{id}`、`PUT /{id}/default`、`POST /{id}/test` |
| **目标服务** | `/v1/target-services` | `GET/POST /`、`GET/PUT/DELETE /{id}` |
| **接口模板** | `/v1/templates` | `GET/POST /`、`GET/PUT/DELETE /{id}`、`POST /{id}/clone`、`PUT /{id}/enabled`、`POST /dry-run` |
| **可视化工作流** | `/v1/workflows` | `GET/POST /`、`GET/PUT/DELETE /{id}`、`POST /{id}/validate`、`POST /{id}/publish`、`GET /{id}/versions`、`POST /{id}/rollback`、`POST /{id}/dry-run`、`POST /presets/import`、`GET /runs`、`GET /runs/{runId}` |
| **企业知识库** | `/v1/knowledge-bases` | `GET/POST /`、`PUT/DELETE /{id}`、`GET /{id}/documents`、`POST /{id}/documents/text`、`POST /{id}/documents/upload`、`POST /{id}/documents/{docId}/reindex`、`DELETE /{id}/documents/{docId}`、`GET /{id}/documents/{docId}/chunks`、`POST /search` |
| **调用审计** | `/v1/audits` | `GET /`（分页条件检索）、`GET /{id}`（脱敏详情） |

### 7.2 Java ↔ Python 内网双向协议（强制校验 `X-Internal-Token`）

- **Java → Python（`http://127.0.0.1:9093`，见 [routes.py](../../../baosys-ai-runtime/app/api/routes.py)）**：
  - `GET /health`：健康探针（返回 Checkpointer 类型与状态）
  - `POST /runtime/v1/chat/stream`：SSE 流式执行主图
  - `POST /runtime/v1/chat/turn`：同步单轮执行主图
  - `POST /runtime/v1/chat/resume`：恢复因小组件/密码/确认挂起的中断线程
  - `DELETE /runtime/v1/threads/{thread_id}`：删除会话时清理 Checkpointer 状态
  - `POST /runtime/v1/workflows/dry-run`：可视化 DAG 工作流沙箱真执行
  - `POST /runtime/v1/kb/ingest`：触发文档解析、切块、向量化入库
  - `POST /runtime/v1/kb/search`：执行权限过滤混合检索与 Rerank
- **Python → Java 受控回调（`http://127.0.0.1:9092/baosys-ai/internal/v1/executor/*`，见 [InternalExecutorController.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/app/controllers/InternalExecutorController.java)）**：
  - `POST /template-steps`：执行接口模板多步 REST 工作流（解封密码票据 + 透传用户 JWT + 记审计）
  - `POST /http`：执行可视化工作流 `http_api` 节点（走目标服务白名单 + 透传用户 JWT + 记审计）
  - `POST /widget-options`：动态加载 `TREE_SELECT` / `SELECT` 等小组件的远端选项
  - `POST /lookup-candidates`：执行联动消歧查询候选列表

---

## 8. 启动运行、生产部署与排错速查

### 8.1 本地一键启动（推荐）

执行根目录启动脚本即可自动拉起全部 Java 服务并**智能联动 `baosys-ai-runtime`**：

```powershell
# 1. 编译打包（产物输出至 out/）
mvn verify -DskipTests

# 2. 一键拉起 Manager (9090/8080)、AI 控制面/网关 (9092/8082) 及 Python 执行面 (本地 5050)
.\startup.bat
```

[scripts/startup.ps1](../../../scripts/startup.ps1)（及 [startup.sh](../../../startup.sh)）在检测到启动列表包含 `baosys-ai.jar` 时，会自动完成以下联动（完整端口映射见 **[端口总览](../../ports.md)**）：
1. 自动对齐 `AI_RUNTIME_BASE_URL`（本地默认 `http://127.0.0.1:5050`，避开 Java `909x` 端口段）与 `AI_RUNTIME_INTERNAL_TOKEN`（优先读取 `baosys-ai-runtime/.env`，否则默认 `baosys-local-dev-runtime-token`）；
2. 若 `127.0.0.1:5050/health` 已运行，直接复用现有实例；
3. 否则按 **`.venv` → `uv` → `docker compose`** 顺序自动拉起 `baosys-ai-runtime`，按 `Ctrl+C` 时按进程树清理并停止本次拉起的容器。

#### 如需单独热重载调试 Python 执行面
```powershell
# 方式 1：本机 uv 热重载
cd baosys-ai-runtime
copy .env.example .env
uv sync --extra dev
uv run uvicorn app.main:app --host 127.0.0.1 --port 5050 --reload

# 方式 2：本机无 Python 时直接 Docker 拉起
cd baosys-ai-runtime
docker compose -f docker-compose.local.yml up --build -d
```
先独立起好 Python 后再运行 `.\startup.bat`，脚本会自动探测并复用该热重载实例。

### 8.2 生产 CI/CD 容器部署拓扑

生产容器编排见 [cicd/app/baosys-ai/compose.yml](../../../cicd/app/baosys-ai/compose.yml) 与 [cicd/app/baosys-ai/nginx.conf](../../../cicd/app/baosys-ai/nginx.conf)：
- 三个容器均加入内网 `baosys-net`，启动依赖链：`baosys-manager` & `baosys-ai-runtime` (healthy) → `baosys-ai` (healthy) → `baosys-ai-web`。
- `baosys-ai-runtime` **不对外映射宿主机端口**，仅对内网开放 `9093` 且强制 `AI_RUNTIME_ALLOW_INSECURE_DEV=false`。
- Nginx 对 `/api/baosys-ai/` 显式配置了 `proxy_buffering off;` 与 `proxy_read_timeout 180s;`，确保 LangGraph SSE 流式对话与语音流不被网关缓冲卡住。
- 推荐生产 PostgreSQL 使用 `pgvector/pgvector:pg17` 镜像以发挥原生向量检索性能。

### 8.3 关键环境变量速查表

| 所属服务 | 环境变量 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `baosys-ai-service` | `AI_CRYPTO_MASTER_KEY` | 空（开发生成临时密钥） | **生产必填**：32 字节 Base64 主密钥，用于加密模型 API Key 与密码保险箱 |
| `baosys-ai-service` | `AI_RUNTIME_BASE_URL` | `http://127.0.0.1:9093` | Python 执行面地址（`startup.bat` 本地拉起自动注入 `5050`，生产容器内网为 `http://baosys-ai-runtime:9093`） |
| `baosys-ai-service` | `AI_RUNTIME_INTERNAL_TOKEN` | 空（`startup.bat` 自动填充本地默认串） | 与 Python 共享的内网零信任密钥（两边必须一致） |
| `baosys-ai-service` | `AI_KB_STORAGE_DIR` | `./data/kb-docs` | 知识库上传原始文件的本地/挂载存储目录 |
| `baosys-ai-runtime` | `AI_RUNTIME_CHECKPOINTER_BACKEND` | `postgres` | `postgres` 或 `memory`（无 DB 时可临时切换内存检查点） |
| `baosys-ai-runtime` | `AI_RUNTIME_DATABASE_URL` | 空 | PostgreSQL 连接串（用于 `ai_runtime` 检查点与 `ai` 知识库检索） |
| `baosys-ai-runtime` | `AI_RUNTIME_JAVA_CALLBACK_URL` | `http://127.0.0.1:9092/baosys-ai` | Python 回调 Java 受控执行器的内网地址 |
| `baosys-ai-runtime` | `AI_RUNTIME_MAX_WORKFLOW_STEPS` | `30` | DAG 工作流防死循环最大步数护栏 |
| `baosys-ai-runtime` | `AI_RUNTIME_NODE_TIMEOUT_SECONDS` | `45` | DAG 单个非交互节点最大超时秒数 |
| `baosys-ai-runtime` | `AI_RUNTIME_ROUTER_SHORTLIST_THRESHOLD` / `TOP_K` | `12` / `8` | 触发两阶段意图路由初筛的候选数阈值与截断 Top-K |

### 8.4 常见问题快速排查

| 现象 | 常见原因 | 排查与解决 |
| :--- | :--- | :--- |
| 看不到工作台菜单或悬浮助手球 | 账号缺少 `AI` 或 `AI:chat:use` 权限 | 在 `baosys-manager` 给当前账号/角色授予 `AI` 及对应 `AI:*` 权限，重新登录刷新 JWT |
| 对话 / RAG / 工作流调试报 `503` 或 `401` | `baosys-ai-runtime` 未启动，或两端 `AI_RUNTIME_INTERNAL_TOKEN` 不一致 | 先访问 `http://127.0.0.1:5050/health`（本地）确认存活，再核对两端 Token 配置 |
| 对话流式输出“整段卡顿后一次性弹出” | 反向代理开启了响应缓冲 | 检查 Nginx `/api/baosys-ai/` 块是否配置了 `proxy_buffering off;` |
| 调业务接口提示目标服务未登记或 403 | 未在「目标服务」配置白名单，或当前用户缺少对应业务权限（如 `MGR:user:add`） | 先检查「目标服务」Base URL，再核对当前登录用户本身是否拥有目标业务接口权限 |
| 知识库上传后检索结果不精准 | 未配置 `EMBEDDING` 模型（仅走全文召回） | 在「模型中心」添加并启用 `EMBEDDING`（可选 `RERANK`）模型后，对文档执行「重建索引」 |
