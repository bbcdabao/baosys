# BaoSys AI 子系统（`baosys-ai`）落地详细说明与工程指南

> 本文基于仓库**当前最新落地的真实代码、Flyway 数据库迁移脚本（V1 ~ V7）与部署编排配置**编写，面向架构师、研发工程师与运维人员，全面覆盖架构设计、LangGraph 主图与子图实现、工作流画布与编译器细节、RAG 混合检索、安全隔离、数据库表结构、API 契约、部署运维及测试验证。
>
> **相关文档导航**：[业务详细介绍](./README.md) · [全平台端口总览](../../ports.md) · [Python 执行面启动说明](../../../baosys-ai-runtime/README.md) · [环境变量配置说明](../../environment-variables.md) · [新子系统接入规范](../../subsystem-integration-guide.md)

---

## 1. 总体架构与核心设计原则

### 1.1 设计目标：简单、可靠、高确定性、低运维成本
BaoSys AI 采用 **“Java 控制面 × Python LangGraph 执行面 × 单一 PostgreSQL 17 底座”** 的双核解耦架构：

- **职责清晰，安全留在 Java**：权限前置裁剪、API Key 加密、密码内存保险箱、白名单防 SSRF、下游业务接口调用与脱敏审计全部由 Java 控制面负责；Python 执行面专注“图编排、路由、DAG 编译与知识库检索”，**零密钥/零 JWT/零密码持久化**。
- **执行引擎单一化**：已彻底消除旧版双轨引擎冗余，顶层主图统一收敛为 **闲聊（`direct_chat`）/ 知识库问答（`rag_qa`）/ 可视化工作流（`visual_workflow_dispatch`）** 三条确定性主航道（外加低置信度 `clarify_intent` 意图澄清闭环），`ApiTemplate` 回归干净的**业务接口连接器**定位。
- **零重中间件**：不引入 Milvus、Redis 或消息队列；单一 **PostgreSQL 17** 实例通过 `schema: ai`（业务配置、知识库向量/trigram 索引、审计与运行轨迹）和 `schema: ai_runtime`（LangGraph Checkpointer 断点状态）承载全部持久化数据。

### 1.2 系统落地架构全景图

#### （1）总体分层与核心链路

```mermaid
flowchart TB
    AiUI["前端工作台\nbaosys-ai-ui (Vue 3 · 画布 · 知识库)"]
    FloatUI["全平台悬浮助手\nBaoAiAssistant (SSE 真流式)"]

    Nginx["Nginx 反向代理\n/baosys-ai/* · proxy_buffering off"]
    AiWeb["baosys-ai-web · 8082\nWebFlux 网关 · 入口权限 AI · CSRF"]

    JavaCtrl["Java 控制面: baosys-ai-service (Java 25 · 9092)\n权限裁剪 · 快慢模型 · 语音 · 密码保险箱 · 防 SSRF · 脱敏审计"]
    PyRuntime["Python 执行面: baosys-ai-runtime (Python 3.12 · 5050)\nLangGraph 主图 · 两阶段路由 · DAG 编译器 · 企业 RAG 引擎"]

    PG[("PostgreSQL 17 单一底座\nschema: ai (14 表 / pgvector / pg_trgm)\nschema: ai_runtime (Checkpointer)")]
    ModelCloud["外部 / 本地大模型\n百炼 · DeepSeek · OpenAI · Ollama"]
    TargetBiz["下游 BaoSys 业务系统\nbaosys-manager / 任意业务"]

    AiUI --> Nginx
    FloatUI --> Nginx
    Nginx --> AiWeb
    AiWeb --> JavaCtrl
    JavaCtrl <-- "内网 HTTP/SSE + X-Internal-Token\n受控回调执行 (解封即焚 / JWT 透传)" --> PyRuntime
    JavaCtrl --> PG
    PyRuntime --> PG
    JavaCtrl -- "ASR / TTS" --> ModelCloud
    PyRuntime -- "LLM / Embedding / Rerank" --> ModelCloud
    JavaCtrl -- "白名单 + 透传用户 JWT" --> TargetBiz
```

#### （2）双核内部模块与安全边界

```mermaid
flowchart LR
    Entry["baosys-ai-web · 8082\n网关入口 · AI 权限 & CSRF"]

    subgraph JavaCtrl["Java 控制面 · 受信安全域 (9092 · 持密钥/JWT/保险箱)"]
        direction TB
        ChatGw["LangGraphChatGateway\n权限前置裁剪 · 快慢模型 · SSE"]
        CtrlSvc["中台管理 & 语音服务\n模型 · 工作流 · KB · ASR/TTS"]
        Vault["SensitiveSlotVault\nAES-256-GCM 内存保险箱 (10m TTL)"]
        SafeExec["受控内部执行器\n白名单防 SSRF · JWT 透传 · 脱敏审计"]
        Vault -. "校验归属 · 解封即焚" .-> SafeExec
    end

    subgraph PyRuntime["Python 执行面 · 无密钥隔离域 (5050 · 零密钥/仅内网)"]
        direction TB
        MainGraph["LangGraph 顶层主图\n两阶段路由 · 意图澄清"]
        DslComp["DAG 工作流编译器\n8 种节点 · 取消短路 · Dry-Run"]
        RagSvc["企业 RAG 引擎\n文档解析 · 混合检索 · Rerank"]
        LlmCli["动态模型客户端\nLLM · Embedding · Rerank"]
        MainGraph --> DslComp
        MainGraph --> RagSvc
        MainGraph --> LlmCli
    end

    subgraph PG["PostgreSQL 17 单一底座"]
        direction TB
        SchemaAi[("schema: ai\n14 业务表 · pgvector · pg_trgm")]
        SchemaRt[("schema: ai_runtime\nLangGraph Checkpointer")]
    end

    ModelCloud["外部 / 本地大模型\n百炼 · DeepSeek · Ollama"]
    TargetBiz["下游业务系统\nbaosys-manager 等"]

    %% 入口流量
    Entry --> ChatGw
    Entry --> CtrlSvc
    Entry -. "密码旁路（明文绝不经 Python/LLM）" .-> Vault

    %% 双核内网零信任交互 (X-Internal-Token)
    ChatGw -- "HTTP/SSE + X-Internal-Token" --> MainGraph
    CtrlSvc -- "Dry-Run 沙箱" --> DslComp
    CtrlSvc -- "文档入库 / 检索" --> RagSvc
    DslComp -. "受控回调（仅传 vault:// 票据）" .-> SafeExec

    %% 存储与外部调用
    JavaCtrl -- "配置 / 会话 / 脱敏审计" --> SchemaAi
    RagSvc --> SchemaAi
    MainGraph --> SchemaRt
    LlmCli -- "LLM / Embedding / Rerank" --> ModelCloud
    CtrlSvc -- "ASR / TTS" --> ModelCloud
    SafeExec -- "白名单 + 透传用户 JWT" --> TargetBiz

    %% 信任域边界样式（兼顾亮/暗主题）
    style JavaCtrl fill:#2563eb14,stroke:#2563eb,stroke-width:2px
    style PyRuntime fill:#7c3aed14,stroke:#7c3aed,stroke-width:2px,stroke-dasharray:6 4
    style PG fill:#0d948814,stroke:#0d9488,stroke-width:1.5px
    style Vault fill:#dc262618,stroke:#dc2626,stroke-width:1.5px
```

### 1.3 代码模块清单与依赖边界

> 完整本地与生产容器端口映射见 **[本地开发与部署端口总览](../../ports.md)**。

| 模块路径 | 技术栈 | 职责边界 |
| :--- | :--- | :--- |
| [baosys-ai/baosys-ai-api](../../../baosys-ai/baosys-ai-api) | 纯 Java 25（零 Web 依赖） | 8 个契约接口（`contract/*Api.java`）及全部请求/响应 DTO、枚举 |
| [baosys-ai/baosys-ai-service](../../../baosys-ai/baosys-ai-service) | Java 25 + Spring Boot MVC + Flyway | **控制面与安全网关**：模型/服务/接口/工作流/知识库/审计服务、快慢模型路由、语音管线、密码保险箱、受控下游执行器、SSE 代理与消息落库 |
| [baosys-ai-web](../../../baosys-ai-web) | Spring Cloud Gateway WebFlux | **入口网关与 SPA 宿主**：校验 `AI` 入口权限与 CSRF，托管前端静态构建产物并代理 `/api/baosys-ai/*` |
| [baosys-ai-ui](../../../baosys-ai-ui) | Vue 3.5 + TypeScript + Arco Design + `@vue-flow/core` + `@dagrejs/dagre` | **独立工作台**：对话台、模型中心、目标服务、专业可视化工作流画布、接口连接器管理、知识库管理、审计日志 |
| [baosys-common-ui/src/ai](../../../baosys-common-ui/src/ai) | Vue 3 共享组件库 | **全平台悬浮助手**：`BaoAiAssistant.vue`（SSE 真流式 + 引用溯源 + 页面上下文）、`WorkflowWidgetCard`、`WorkflowConfirmCard`、`WorkflowStepTimeline` |
| [baosys-ai-runtime](../../../baosys-ai-runtime) | Python 3.12 + FastAPI + LangGraph + psycopg3 | **LangGraph 执行面**：顶层确定性主图、两阶段路由、DAG 工作流编译器与护栏、交互式 Dry-Run 会话池、企业 RAG 解析与中文混合检索 |

---

## 2. 顶层 LangGraph 主图与确定性路由机制

### 2.1 统一三路主航道 + 意图澄清拓扑

顶层主图定义在 [main_graph.py](../../../baosys-ai-runtime/app/graphs/main_graph.py)，执行链路极简清晰：

```mermaid
flowchart TD
    Start((START)) --> Ctx["context_loader\n重置当轮产物 · 注入 source_system_code / voice_reply"]
    Ctx --> Router["intent_router\n精确示例直通 → Stage-1 词法/语义粗排 → Stage-2 fastModel 分类\n(携带最近 6 轮对话摘要 + pageContext)"]

    Router -- "直接闲聊 / 路由异常降级" --> Direct["direct_chat\n主模型流式回复 (异常时附显式降级提示)"]
    Router -- "知识库问答" --> Rag["rag_qa\n多轮追问词扩展 + 权限隔离混合检索 + 引用溯源流式回答"]
    Router -- "高置信度命中工作流" --> Visual["visual_workflow_dispatch\n编译并执行锁定版本的可视化 DAG 子图"]
    Router -- "意图标糊 / confidence < 0.6" --> Clarify["clarify_intent\ninterrupt() 挂起返回可点击候选按钮 (LOOKUP_DISAMBIGUATING)"]

    Clarify -- "选中工作流" --> Visual
    Clarify -- "选中知识库" --> Rag
    Clarify -- "输入新问题" --> Direct
    Clarify -- "取消" --> Synth

    Direct --> Synth["response_synthesizer\n整理最终回复与执行元数据"]
    Rag --> Synth
    Visual --> Synth
    Synth --> EndNode((END))
```

### 2.2 路由精度与确定性保障清单

1. **毫秒级精确命中直通**：用户输入若精确命中某个授权工作流的 `sampleUtterances`，直接进入 `visual_workflow_dispatch`，跳过路由 LLM 调用。
2. **两阶段粗排支持百级工作流（[two_stage_router.py](../../../baosys-ai-runtime/app/graphs/two_stage_router.py)）**：
   - 授权工作流数超过阈值（默认 `AI_RUNTIME_ROUTER_SHORTLIST_THRESHOLD=12`）时启动 Stage-1；
   - **词法 + 双语 Bigram + 子系统亲和度评分**：按中英文分词、示例短语匹配及当前 `sourceSystemCode == targetSystemCode` 加分初筛；
   - **可选缓存 Embedding 语义粗排**：若系统配置了 `EMBEDDING` 模型，自动使用进程内有界 LRU 缓存（key 为 `(workflow_id, version, provider, model)`，上限 512）缓存工作流签名向量，将余弦相似度与词法分融合取 Top-K（默认 `8`）；Embedding 异常时静默无缝回退至词法分。
3. **快慢模型自动分流（[ModelRoutingService.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/infra/model/ModelRoutingService.java)）**：
   - `findFastLlmModel(primaryModelId)` 优先查找 `capabilitiesJson` / `defaultParamsJson` 中显式标记 `fastModel=true`、`fast=true` 或 `role="FAST"` 的启用 LLM；其次匹配与主模型不同且名称/编码含 `turbo`/`flash`/`mini`/`lite`/`fast`/`haiku`/`nano` 的高速轻量模型；未配置时执行面自动复用主模型。
   - `intent_router` 与工作流中 `modelRole="FAST"` 的节点优先走 `fastModel`，终态总结与对话走主模型。
4. **低置信度意图澄清不盲猜**：
   - 路由模型返回 `intent="CLARIFY"`，或返回工作流但 `confidence < 0.6` 且存在其他候选工作流/知识库时，进入 `clarify_intent` 节点，生成最多 4 个候选按钮（复用了前端原生 `workflow.lookupCandidates` 交互协议）并调用 `interrupt()` 挂起；用户点击序号按钮后无缝直达目标工作流或知识库。
5. **路由异常显式降级**：
   - 当存在授权工作流/知识库而路由 LLM 抛异常时，记录 `router_meta["routerError"]`，不再静默冒充正常回答，而是明确提醒用户“意图路由临时降级为通用对话模式，未查询企业内部数据或执行业务工作流”。
6. **会话 TTL 与 Checkpointer 脑裂防线**：
   - Java `ai_conversation` 挂起态 TTL 为 **10 分钟**。当会话过期后用户发起新对话，`LangGraphChatGateway` 自动清空本地挂起态与密码保险箱，并通过 `RuntimeChatPayload.resetInterrupted = true` 通知 Python 侧先安全清理残留中断线程（`_clear_expired_interrupt`），再按新对话处理；若用户点击已过期的确认/提交按钮，则清理残留中断并抛出 `409 (AI_409_302)`。
7. **工作流终态 LLM 真流式且绝不泄露中间节点**：
   - [routes.py](../../../baosys-ai-runtime/app/api/routes.py) 开启 `graph.astream(..., stream_mode=["messages", "updates"], subgraphs=True)`；
   - [compiler.py](../../../baosys-ai-runtime/app/dsl/compiler.py) 仅为**非 `jsonMode` 且直连 `end` 节点或显式开启 `streamToUser=true`** 的 `llm` 节点打上 `baosys_stream_output` 标签，确保中间 JSON 抽取节点绝不会泄漏给前端气泡。

---

## 3. 核心链路端到端时序图

以“语音触发外包入职建号工作流（含知识库查规范 + 密码保险箱 + 二次确认卡 + 受控回调执行 + 终态流式汇报）”为例：

```mermaid
sequenceDiagram
    autonumber
    actor User as 用户 (悬浮助手 / AI工作台)
    participant Web as baosys-ai-web (8082)
    participant Java as baosys-ai-service (9092)
    participant Vault as SensitiveSlotVault (内存保险箱)
    participant Py as baosys-ai-runtime (5050)
    participant LLM as 大模型 (快模型/主模型)
    participant Biz as 下游业务系统 (如 baosys-manager)

    User->>Web: 1. 语音输入“给外包新人 demo_ops 开个测试账号” (16kHz WAV)
    Web->>Java: POST /api/baosys-ai/v1/voice/asr (校验 AI 权限与 CSRF)
    Java->>LLM: 调用 ASR 模型转写文本
    Java-->>User: 返回识别文本并自动发起流式对话

    User->>Web: 2. POST /api/baosys-ai/v1/chat/turns/stream (携带 pageContext)
    Web->>Java: 转发并附带当前用户 Bearer JWT
    Java->>Java: 权限前置过滤工作流/知识库 · 解析 primaryModel + fastModel
    Java->>Py: POST /runtime/v1/chat/stream (X-Internal-Token + 运行时配置)
    Py->>LLM: Stage-2 fastModel 结合历史摘要与 pageContext 路由至目标工作流
    Py->>Py: 执行 knowledge_retrieval 查安全规范 + llm(FAST/jsonMode) 抽取参数
    Py->>Py: 到达 human_input(PASSWORD / MINI_FORM) → interrupt() 挂起至 ai_runtime
    Py-->>Java: SSE 推送节点进度、interrupt 载荷与 done
    Java-->>User: 弹出原生密码掩码框 / 微表单小组件

    Note over User,Vault: 安全红线：密码明文直入 Java 内存保险箱，绝不传给 Python 或 LLM，绝不落库！
    User->>Java: 3. POST /v1/chat/turns/{uuid}/secure-slot (或 /widget-input)
    Java->>Vault: AES-256-GCM 内存加密暂存 (10m TTL)，签发 vault://tk_xxx
    Java->>Py: POST /runtime/v1/chat/resume (仅传匿名票据 vault://tk_xxx)
    Py->>Py: 到达 human_input(CONFIRM_CARD) → interrupt() 返回脱敏确认卡
    Java-->>User: 展示高危二次确认卡（支持取消或编辑）

    User->>Java: 4. POST /v1/chat/turns/{uuid}/confirm
    Java->>Py: POST /runtime/v1/chat/resume (action=CONFIRM)
    Py->>Py: condition 节点校验 {{n_confirm.approved}} == true → 路由至 http_api
    Py->>Java: POST /internal/v1/executor/http (或 /template-steps) + 票据 + X-User-Authorization
    Java->>Vault: 校验账号与会话归属并解封明文
    Java->>Biz: 按目标服务白名单组装请求 + 原样透传用户 Bearer JWT
    Biz-->>Java: 返回业务结果
    Java->>Vault: 立即焚毁会话密码票据 + 写入脱敏审计 ai_invocation_audit
    Java-->>Py: 返回脱敏数据、httpStatus、bizCode 与 auditId
    Py->>LLM: 终态流式节点 (baosys_stream_output) 实时吐出回复 Token
    Py-->>Java: 流式 delta + done (含 workflowNodeTraces)
    Java-->>User: 逐字展示回复、记录 ai_workflow_run 轨迹并分句语音播报
```

---

## 4. 五大核心子引擎工程实现细节

### 4.1 可视化 DAG 工作流引擎 & 接口连接器合一

#### 4.1.1 后端编译器与运行护栏（[compiler.py](../../../baosys-ai-runtime/app/dsl/compiler.py) & [expressions.py](../../../baosys-ai-runtime/app/dsl/expressions.py)）
- **LRU 编译缓存**：以 `(workflow_id, version, dsl_sha256)` 为键缓存已编译的 LangGraph `StateGraph`（上限 128）。
- **静态结构校验（[WorkflowDslValidator.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/infra/workflow/WorkflowDslValidator.java)）**：发布与 Dry-Run 前校验单 `start`、至少一个 `end`、边引用有效性、节点必填配置（已支持 `http_api` 直接绑定 `apiTemplateId` 放行），并检测环路给出告警。
- **零 `eval` 安全表达式引擎**：`expressions.py` 采用确定性词法解析，支持 `==`、`!=`、`>`、`>=`、`<=`、`<`、`contains`、`not_contains`、`is_empty`、`is_not_empty` 及 `AND`/`OR` 组合；非法无比较符裸字符串默认判 `False`（绝不恒为真）。
- **8 种核心节点实现契约**：

| 节点类型 (`type`) | 关键配置项 | 输出变量（可供下游 `{{nodeId.field}}` 引用） |
| :--- | :--- | :--- |
| `start` | — | `userQuery`、`pageContext`、初始 `inputs` |
| `llm` | `modelRole` (`DEFAULT`/`FAST`)、`jsonMode`、`outputFields`、`streamToUser`、`prompt` | `text`；`jsonMode=true` 时额外展开解析后的顶层 JSON 字段 |
| `knowledge_retrieval` | `knowledgeBaseIds`（空表示全部有权库）、`queryTemplate`、`topK`、`useRerank` | `context`、`hitCount`、`query`（并自动汇总 `citations`） |
| `condition` | 出边 `condition` 表达式与 `isDefault: true` 默认分支 | 按边顺序短路求值，无匹配则走默认边 |
| `human_input` | `widgetType`（`CONFIRM_CARD`/`MINI_FORM`/`PASSWORD` 及 10 种表单控件）、`templateId`、`slotKey`/`slotKeys`、`prefillMappings`、`riskLevel`、`promptTemplate` | `CONFIRM_CARD`：`approved`、`cancelled`；`PASSWORD`：`vaultTicket`、`filled`；`MINI_FORM`：各槽位键名 + `values`；其他控件：`value` + `<slotKey>` |
| `http_api` | **模式 A（推荐）**：绑定 `apiTemplateId` + `slotMappings`（回调 `/template-steps` 复用多步编排、参数脱敏与业务错误码）；**模式 B**：自定义 `targetServiceCode`、`method`、`path`、`query`、`headers`、`bodyTemplate`、`sensitiveKeys`、`responseExtractPath` | `data`、`success`、`httpStatus`、`bizCode`、`auditId`、`errorMessage`、`stepResults` |
| `sub_workflow` | `subWorkflowCode` / `subWorkflowId`、`queryTemplate` | `replyText`、`output`（强制嵌套深度 ≤ 3 层） |
| `end` | `replyTemplate`（留空则自动取上游节点回复） | 写入最终 `reply_text` 结束子图 |

- **取消安全短路**：任意 `human_input` 节点（不仅限于 `CONFIRM_CARD`，包含 `PASSWORD`/`MINI_FORM`/`TEXT` 等全部类型）在收到 `CANCEL` 时均设置 `DslGraphState.cancelled = True`，经条件边直接短路跳转至 `END`，绝不误触下游 `http_api` 写接口。
- **执行护栏**：防死循环步数上限（`AI_RUNTIME_MAX_WORKFLOW_STEPS=30`）、单非交互节点超时（`AI_RUNTIME_NODE_TIMEOUT_SECONDS=45s`）、总工作流超时（`AI_RUNTIME_WORKFLOW_TIMEOUT_SECONDS=90s`）、子流最大嵌套 3 层。
- **不可变版本发布与会话版本锁定**：发布写入 `ai_workflow_version`（版本号单调递增），回滚基于历史版本 DSL 生成新的递增版本；挂起中的会话锁定启动时的 `(active_workflow_id, active_workflow_version)`，避免发版导致断点状态错位。

#### 4.1.2 接口一键生成工作流（[VisualWorkflowAppService.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/app/services/VisualWorkflowAppService.java)）
- 提供幂等接口 `POST /v1/workflows/from-template/{templateId}`（前端在 [TemplateManagementView.vue](../../../baosys-ai-ui/src/views/template/TemplateManagementView.vue) 提供「生成工作流」按钮）；
- 自动读取接口连接器的槽位、敏感标记、确认策略与回复模式，装配标准可视化 DAG：`start → llm(FAST 参数抽取) → human_input(MINI_FORM 关联 templateId 动态加载 12 种小组件/权限树) → [human_input(CONFIRM_CARD) + condition 分支] → http_api(绑定 apiTemplateId) → [llm(终态流式润色)] → end`。

#### 4.1.3 前端可视化编排画布与交互式 Dry-Run
编排器位于 [baosys-ai-ui/src/views/workflow/](../../../baosys-ai-ui/src/views/workflow/)，采用清晰模块化拆分：
- [WorkflowEditorView.vue](../../../baosys-ai-ui/src/views/workflow/WorkflowEditorView.vue)：基于 `@vue-flow/core`、`@vue-flow/background`、`@vue-flow/controls`、`@vue-flow/minimap` 的专业画布，支持拖拽添加、连线、`@dagrejs/dagre` 自动分层美化布局、撤销/重做与 Dry-Run 节点状态实时高亮；
- [nodeRegistry.ts](../../../baosys-ai-ui/src/views/workflow/nodeRegistry.ts)：8 种节点元信息、配置完整性实时预警检查、拓扑上游可用变量自动推导、条件表达式双向解析/序列化与 Dagre 布局计算；
- [WorkflowNodeCard.vue](../../../baosys-ai-ui/src/views/workflow/components/WorkflowNodeCard.vue)：自定义专业节点卡片（显示类型徽标、摘要、配置预警与 Dry-Run 耗时/状态）；
- [NodeInspectorPanel.vue](../../../baosys-ai-ui/src/views/workflow/components/NodeInspectorPanel.vue)：去手写化属性面板（知识库/目标服务/接口连接器/子工作流下拉选择、上游变量一键插入气泡、键值对编辑器）；
- [ConditionEdgeEditor.vue](../../../baosys-ai-ui/src/views/workflow/components/ConditionEdgeEditor.vue)：可视化 `IF/ELSE` 条件构建器与默认兜底分支开关；
- [WorkflowDryRunDrawer.vue](../../../baosys-ai-ui/src/views/workflow/components/WorkflowDryRunDrawer.vue)：可恢复中断的真交互式沙箱调试台——后端由 Python `_DryRunSessionStore`（隔离临时 `MemorySaver`，TTL 900s，上限 64 会话）支撑 `dryRunId` 多轮中断恢复，前端直接复用 `@baosys/common-ui/ai` 的 `WorkflowWidgetCard` 与密码安全通道，敏感密码仍走 Java 保险箱票据化并在调试完成后即焚。

### 4.2 企业知识库 RAG 流水线

```mermaid
flowchart TB
    subgraph Ingest["文档入库流水线"]
        Req["上传文件 (/documents/upload) 或粘贴文本 (/documents/text)"]
        Split{"文件上传 或 >32KB?"}
        Sync["同步入库 (小纯文本立即可搜)"]
        Async["写状态 INDEXING 立即返回\nJava 25 虚拟线程 + MDC(traceId) 后台异步执行"]
        PyIngest["Python 解析 (MD/TXT/PDF/DOCX/HTML/JSON/CSV)\n按 chunk_size/overlap 切块 + Embedding 向量化"]
        TxSave["PostgresKnowledgeStore.save_document_chunks\n单事务 (conn.transaction()) 原子删旧插新 + 更新 READY"]
        Req --> Split
        Split -- "否" --> Sync --> PyIngest
        Split -- "是" --> Async --> PyIngest
        PyIngest --> TxSave
    end

    subgraph Search["权限隔离中文混合检索流水线"]
        Expand["多轮短追问/指代词自动拼入上轮核心语义"]
        AuthSQL["SQL 强制前置权限过滤\nALL_AI_USERS / OWNER_ONLY / PERMISSION_REQUIRED\n(知识库级 + 文档级双过滤)"]
        Dense["第 1 路：密集向量检索\n自动探测 pgvector <=> 余弦距离 (无扩展则 JSONB 余弦回退)"]
        Sparse["第 2 路：中文友好文本召回\n双语词元提取 (extract_search_tokens) + TSVECTOR\n+ 自动探测 pg_trgm (similarity / word_similarity)"]
        Fuse["RRF 倒排秩融合 + 可选 Rerank 模型精排 → 引用溯源回答"]
        Expand --> AuthSQL --> Dense & Sparse --> Fuse
    end
```

- **大文档不阻塞**：`KnowledgeBaseAppService.uploadFileDocument` 与大文档重索引使用虚拟线程异步执行并复制恢复 `MDC`，前端 [KnowledgeBaseView.vue](../../../baosys-ai-ui/src/views/knowledge/KnowledgeBaseView.vue) 在存在 `INDEXING`/`PENDING` 文档时自动每 2.5 秒轮询刷新至全部就绪。
- **双扩展优雅降级**：`V4` 自动探测 `pgvector`，`V6` 自动探测 `pg_trgm` 并建立 `GIN (content gin_trgm_ops)` 索引；标准 PostgreSQL 17 镜像即使未安装扩展也可零报错启动并自动回退至 JSONB 余弦 + 双语分词召回。

### 4.3 模型路由与双向语音管线
- **5 类模型**：`LLM`、`ASR`、`TTS`、`EMBEDDING`、`RERANK`；
- **6 种协议**：`OPENAI_COMPATIBLE`、`DASHSCOPE_CHAT_AUDIO`、`DASHSCOPE_QWEN_TTS`、`OPENAI_WHISPER`、`OPENAI_AUDIO_SPEECH`、`BROWSER_WEB_SPEECH`；
- **连接池复用**：Python 侧 `HttpJavaExecutorClient` 复用共享 `httpx.AsyncClient` 连接池并在 FastAPI `lifespan` 优雅关闭，避免高频回调端口耗尽；
- **无 FFmpeg 语音管线**：前端浏览器内基于 `AudioContext` 采集 PCM 直出 16kHz 单声道 WAV，后端 [VoiceAppService.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/app/services/VoiceAppService.java) 负责 ASR 转写与分句流式 TTS（经 `VoiceTextSanitizer` 自动清洗 Markdown/代码块）；未配置云端语音模型时自动降级浏览器原生 Speech API。

### 4.4 前端工作台路由与全平台悬浮助手
- **`baosys-ai-ui` 8 大视图路由（[baosys-ai-ui/src/router/index.ts](../../../baosys-ai-ui/src/router/index.ts)）**：
  - `/overview`（AI 能力全景默认首页，仅需 `AI` 入口权限）、`/chat`（`AI:chat:use`）、`/models`（`AI:model:list`）、`/services`（`AI:service:list`）、`/workflows` 与 `/workflows/:id/editor`（`AI:workflow:list`）、`/templates`（`AI:template:list`）、`/knowledge`（`AI:kb:list`）、`/audits`（`AI:audit:list`）。
- **公共悬浮助手（[BaoAiAssistant.vue](../../../baosys-common-ui/src/ai/BaoAiAssistant.vue)）**：
  - 已切换为 `/chat/turns/stream` **真流式 SSE**，内置 CSRF Token 获取、`401` 自动 `refreshLogin` 重试、`AbortController` 关闭抽屉/新对话自动中止流；
  - 自动采集并透传 `pageContext: { path, hash, title, systemCode }`；
  - 实时展示阶段提示、逐字打字机回复、执行步骤时间线及可折叠知识库引用溯源卡片（`citations`）。

### 4.5 五道安全与隔离防线
1. **入口网关校验**：`baosys-ai-web`（8082）强制校验 `AI` 系统入口权限与 CSRF；
2. **两级 RBAC + 身份透传**：Java 侧按当前 JWT 权限前置过滤工作流与知识库，下游业务调用原样透传用户 Bearer JWT，由目标业务服务 `@PreAuthorize` 再次独立鉴权；
3. **密码内存保险箱（[SensitiveSlotVault.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/infra/workflow/SensitiveSlotVault.java)）**：`PASSWORD` 明文以 AES-256-GCM 暂存于 Java 内存（10m TTL），Python 仅持有 `vault://tk_*` 匿名票据，回调解封后即焚；
4. **内网零信任与出站安全护栏**：Python 端口不对外暴露，Java ↔ Python 双向强制校验 `X-Internal-Token`；所有下游 HTTP 调用强制命中 `ai_target_service` AI 出站配置（支持 `STATIC_URL` 与 `SERVICE_DISCOVERY` 双模式寻址、服务级 AES-256-GCM 加密 `STATIC_HEADER`、响应协议适配）与 [OutboundPathGuard](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/infra/outbound/OutboundPathGuard.java)（全局拦截 `/actuator/**`、`/internal/**`、`/oauth2/**`、`/.well-known/**` 并支持可选路径前缀白名单）；
5. **脱敏审计与状态隔离**：`MainGraphState` / `DslGraphState` 严禁存入 `apiKey`、`bearerToken`、原始密码；每次下游调用自动写入脱敏审计 `ai_invocation_audit` 并贯通 `X-Trace-Id`。

#### 受控出站代理调用链路（Java MVC 控制面居中收口 × Python 沙盒执行）

![BaoSys AI 受控出站代理调用链路](./ai-outbound-proxy-callflow.svg)

> **核心架构亮点**：
> - **Python 执行面内网零直连“沙盒”**：`baosys-ai-runtime` 完全运行在内网沙盒中——它**既不需要知道下游服务的真实 IP 与寻址方式、也不接触外部系统 API Key、更拿不到明文密码**，所有出站动作必须携带 `X-Internal-Token` 反向回调 Java 控制面受控代发；
> - **Java MVC + Java 25 虚拟线程统一出站代理**：区别于负责纯转发的 WebFlux 入站网关（`baosys-ai-web`），AI 出站代理与数据库、密码内存保险箱、路径护栏、AES-GCM 静态头解密及脱敏审计紧密耦合；依托全局开启的 Java 25 虚拟线程（`spring.threads.virtual.enabled=true`），同步 `RestClient` 阻塞等待下游响应时自动释放载体线程，兼得高并发 IO 吞吐与同步代码的简单、稳定、易排错。

---

## 5. 数据库全景设计（PostgreSQL 17 · Flyway V1 ~ V7）

AI 子系统使用两个独立 Schema，与 `manager` 完全隔离：
- **`schema: ai`**（由 Java Flyway 托管，迁移记录表 `flyway_schema_history_ai`）：承载全部 14 张业务表与索引；
- **`schema: ai_runtime`**（由 V3 创建，Python `AsyncPostgresSaver` 自动建表）：承载 LangGraph 线程 Checkpointer 断点快照。

### 5.1 核心实体关系图（ER）

```mermaid
erDiagram
    ai_model_provider ||--o{ ai_api_template : "可选指定 LLM/TTS"
    ai_model_provider ||--o{ ai_knowledge_base : "可选指定 Embedding/Rerank"
    ai_target_service ||--o{ ai_api_template : "白名单目标服务"

    ai_api_template ||--o{ ai_api_template_slot : "槽位与12种小组件"
    ai_api_template ||--o{ ai_invocation_audit : "接口调用审计"

    ai_conversation ||--o{ ai_message : "对话消息"
    ai_conversation ||--o{ ai_invocation_audit : "关联审计"
    ai_conversation ||--o{ ai_workflow_run : "关联工作流运行"

    ai_knowledge_base ||--o{ ai_kb_document : "知识文档"
    ai_kb_document ||--o{ ai_kb_chunk : "向量/全文/trgm切片"

    ai_workflow ||--o{ ai_workflow_version : "不可变发布快照"
    ai_workflow ||--o{ ai_workflow_run : "运行记录"
    ai_workflow_run ||--o{ ai_workflow_node_run : "节点级轨迹"
```

### 5.2 Flyway 迁移脚本演进（V1 ~ V7）

| 版本脚本 | 涉及表 / 对象 | 核心职责 |
| :--- | :--- | :--- |
| [V1__init_ai.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V1__init_ai.sql) | `ai_model_provider`、`ai_target_service`、`ai_api_template`、`ai_api_template_slot`、`ai_conversation`、`ai_message`、`ai_invocation_audit` | 初始化模型中心、目标服务白名单、接口连接器与槽位、会话消息与脱敏审计 7 张核心表 |
| [V2__workflow_widgets_and_steps.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V2__workflow_widgets_and_steps.sql) | 扩展 `ai_api_template`、`ai_api_template_slot` | 增加多步编排 `workflow_steps_json` 与交互小组件配置 `widget_config_json` |
| [V3__langgraph_runtime_support.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V3__langgraph_runtime_support.sql) | 创建 `schema: ai_runtime` + 扩展 `ai_conversation` | 创建 Checkpointer 专用 Schema；会话表增加 `engine_type`、`thread_id`、`active_workflow_id`、`active_workflow_version` |
| [V4__knowledge_base_pgvector.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V4__knowledge_base_pgvector.sql) | `ai_knowledge_base`、`ai_kb_document`、`ai_kb_chunk` | 知识库元数据、文档状态、切片表（含 `TSVECTOR` 及自动探测 `pgvector` 的 `embedding_vec` 列） |
| [V5__visual_workflow_dsl.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V5__visual_workflow_dsl.sql) | `ai_workflow`、`ai_workflow_version`、`ai_workflow_run`、`ai_workflow_node_run` | 可视化工作流草稿、不可变版本快照、运行记录与节点级输入/输出/耗时轨迹 |
| [V6__kb_trgm_chinese_search.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V6__kb_trgm_chinese_search.sql) | `pg_trgm` 扩展 + `idx_ai_kb_chunk_content_trgm` | 安全尝试启用 `pg_trgm` 并为 `ai_kb_chunk.content` 建立 `GIN (gin_trgm_ops)` 中文检索索引，不可用时优雅跳过 |
| [V7__outbound_service_enhancement.sql](../../../baosys-ai/baosys-ai-service/src/main/resources/db/migration/V7__outbound_service_enhancement.sql) | 扩展 `ai_target_service` + `idx_ai_invocation_audit_system_created` | AI 出站配置升级：`route_mode`（静态 URL / 微服务发现）、服务级加密静态头、外部响应成功判定协议、允许路径前缀白名单、探活路径与子系统调用统计索引 |

---

## 6. 完整 API 契约地图

### 6.1 外部 REST / SSE 接口（经 `baosys-ai-web` 挂载于 `/api/baosys-ai`）

| 契约接口 | 路径前缀 | 关键端点 |
| :--- | :--- | :--- |
| [ChatApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/ChatApi.java) | `/v1/chat` | `GET /sessions`、`GET/DELETE /sessions/{uuid}`、`POST /turns`（同步，支持 `pageContext`）、`POST /turns/stream`（**SSE 真流式**）、`POST /turns/{uuid}/secure-slot`、`POST /turns/{uuid}/widget-input`、`POST /turns/{uuid}/edit-slot/{key}`、`POST /turns/{uuid}/confirm`、`POST /turns/{uuid}/cancel` |
| [VoiceApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/VoiceApi.java) | `/v1/voice` | `GET /capabilities`、`POST /asr`、`POST /tts`、`POST /tts/stream` |
| [ModelProviderApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/ModelProviderApi.java) | `/v1/models` | `GET/POST /`、`GET/PUT/DELETE /{id}`、`PUT /{id}/default`、`POST /{id}/test` |
| [TargetServiceApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/TargetServiceApi.java) | `/v1/target-services` | `GET/POST /`、`GET /discovered-services`、`GET/PUT/DELETE /{id}`、`PUT /{id}/enabled`（一键熔断）、`POST /{id}/test`（探活） |
| [ApiTemplateApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/ApiTemplateApi.java) | `/v1/templates` | `GET/POST /`、`GET/PUT/DELETE /{id}`、`POST /{id}/clone`、`PUT /{id}/enabled`、`POST /dry-run` |
| [VisualWorkflowApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/VisualWorkflowApi.java) | `/v1/workflows` | `GET/POST /`、`GET/PUT/DELETE /{id}`、`POST /{id}/validate`、`POST /{id}/publish`、`GET /{id}/versions`、`POST /{id}/rollback`、`POST /{id}/dry-run`（支持 `dryRunId` 中断恢复）、`POST /from-template/{templateId}`（**接口一键生成工作流**）、`POST /presets/import`、`GET /runs`、`GET /runs/{runId}` |
| [KnowledgeBaseApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/KnowledgeBaseApi.java) | `/v1/knowledge-bases` | `GET/POST /`、`PUT/DELETE /{id}`、`GET /{id}/documents`、`POST /{id}/documents/text`、`POST /{id}/documents/upload`（异步入库）、`POST /{id}/documents/{docId}/reindex`、`DELETE /{id}/documents/{docId}`、`GET /{id}/documents/{docId}/chunks`、`POST /search` |
| [InvocationAuditApi](../../../baosys-ai/baosys-ai-api/src/main/java/baosys/ai/api/module/contract/InvocationAuditApi.java) | `/v1/audits` | `GET /`（分页检索）、`GET /stats`（按子系统维度聚合统计）、`GET /{id}`（脱敏详情） |

### 6.2 Java ↔ Python 内网双向协议（强制校验 `X-Internal-Token`）

- **Java → Python（[routes.py](../../../baosys-ai-runtime/app/api/routes.py)）**：
  - `GET /health`：返回运行状态、Checkpointer 后端类型与 Schema
  - `POST /runtime/v1/chat/stream`：SSE 流式执行主图（事件：`status`、`node_event`、`citation`、`delta`、`interrupt`、`done`、`error`）
  - `POST /runtime/v1/chat/turn`：同步单轮执行主图
  - `POST /runtime/v1/chat/resume`：恢复挂起线程（小组件提交 / 密码票据 / 确认 / 取消 / 意图澄清选择）
  - `DELETE /runtime/v1/threads/{thread_id}`：清理已删除会话的 Checkpointer 线程
  - `POST /runtime/v1/workflows/dry-run`：可视化 DAG 沙箱试运行与多轮中断恢复
  - `POST /runtime/v1/kb/ingest`：解析、切块、向量化并事务写入 `ai_kb_chunk`
  - `POST /runtime/v1/kb/search`：权限前置过滤混合检索与 Rerank
- **Python → Java 受控回调（[InternalExecutorController.java](../../../baosys-ai/baosys-ai-service/src/main/java/baosys/ai/app/controllers/InternalExecutorController.java)，路径前缀 `/baosys-ai/internal/v1/executor`）**：
  - `POST /template-steps`：执行工作流绑定的接口连接器多步编排（含密码解封即焚、JWT 透传与审计）
  - `POST /http`：执行自定义 `http_api` 节点（走目标服务白名单防 SSRF、JWT 透传与审计）
  - `POST /widget-options`：为 `MINI_FORM` / `TREE_SELECT` 等控件实时拉取动态选项树
  - `POST /lookup-candidates`：执行联动消歧查询候选列表

---

## 7. 启动部署、配置清单与回归验证

### 7.1 本地启动与前后端热重载

```powershell
# 1. 全量编译打包（产物输出至根目录 out/）
mvn verify -DskipTests

# 2. 一键拉起 Manager (9090/8080)、AI 控制面/网关 (9092/8082) 并自动联动 Python 执行面 (5050)
.\startup.bat
```

- **单独热重载 Python 执行面**（本地无 Python 时用 Docker Compose）：
  ```powershell
  # 本机 uv 热重载
  cd baosys-ai-runtime
  copy .env.example .env
  uv sync --extra dev
  uv run uvicorn app.main:app --host 127.0.0.1 --port 5050 --reload

  # 或直接 Docker 拉起（端口映射 127.0.0.1:5050 -> 9093）
  docker compose -f baosys-ai-runtime/docker-compose.local.yml up --build -d
  ```
- **单独热重载前端**：`npm.cmd --prefix baosys-ai-ui run dev`（端口 `5175`，代理 `/api/baosys-ai` → `8082`）。

### 7.2 生产容器部署要点（[cicd/app/baosys-ai/](../../../cicd/app/baosys-ai/)）
- 三个容器均接入内网 `baosys-net`，依赖链：`baosys-manager` & `baosys-ai-runtime`（healthy）→ `baosys-ai`（healthy）→ `baosys-ai-web`；
- `baosys-ai-runtime` **不暴露宿主机端口**，仅在容器内网监听 `9093`，且生产强制 `AI_RUNTIME_ALLOW_INSECURE_DEV=false`；
- Nginx 对 `/api/baosys-ai/` 必须关闭响应缓冲并放宽读超时（`proxy_buffering off; proxy_read_timeout 180s;`），避免 SSE 流式对话与语音流卡顿；
- PostgreSQL 17 推荐使用 `pgvector/pgvector:pg17` 镜像，一次性启用原生 `pgvector` + `pg_trgm` 双引擎检索能力。

### 7.3 核心环境变量速查表

| 服务 | 环境变量 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `baosys-ai-service` | `AI_CRYPTO_MASTER_KEY` | 空（开发临时生成） | **生产必填**：32 字节 Base64 主密钥，用于加密模型 API Key 与密码保险箱 |
| `baosys-ai-service` | `AI_RUNTIME_BASE_URL` | `http://127.0.0.1:9093` | Python 执行面地址（`startup.bat` 本地注入 `5050`，生产为 `http://baosys-ai-runtime:9093`） |
| `baosys-ai-service` | `AI_RUNTIME_INTERNAL_TOKEN` | 空（本地脚本自动对齐） | 与 Python 共享的内网零信任 Token，两端必须一致 |
| `baosys-ai-service` | `AI_RUNTIME_READ_TIMEOUT_MS` | `120000` | 调用 Python 执行面的读超时（毫秒） |
| `baosys-ai-service` | `AI_KB_STORAGE_DIR` | `./data/kb-docs` | 知识库上传原始文件存储目录（生产需挂载持久卷） |
| `baosys-ai-service` | `AI_KB_MAX_FILE_SIZE_BYTES` | `15728640` (15MB) | 单文件上传大小上限 |
| `baosys-ai-runtime` | `AI_RUNTIME_INTERNAL_TOKEN` | 空 | 须与 Java 侧 `AI_RUNTIME_INTERNAL_TOKEN` 完全一致 |
| `baosys-ai-runtime` | `AI_RUNTIME_ALLOW_INSECURE_DEV` | `false` | 仅本地开发可设 `true`，生产严禁开启 |
| `baosys-ai-runtime` | `AI_RUNTIME_CHECKPOINTER_BACKEND` | `postgres` | `postgres`（生产）或 `memory`（无库联调） |
| `baosys-ai-runtime` | `AI_RUNTIME_DATABASE_URL` | 空 | PostgreSQL 连接串（供 `ai_runtime` 检查点与 `ai` 知识库检索使用） |
| `baosys-ai-runtime` | `AI_RUNTIME_JAVA_CALLBACK_URL` | `http://127.0.0.1:9092/baosys-ai` | Python 回调 Java 受控执行器的内网基址 |
| `baosys-ai-runtime` | `AI_RUNTIME_MAX_WORKFLOW_STEPS` | `30` | DAG 防死循环最大步数护栏 |
| `baosys-ai-runtime` | `AI_RUNTIME_NODE_TIMEOUT_SECONDS` | `45` | DAG 单个非交互节点最大超时秒数 |
| `baosys-ai-runtime` | `AI_RUNTIME_WORKFLOW_TIMEOUT_SECONDS` | `90` | 单轮工作流总执行超时秒数 |
| `baosys-ai-runtime` | `AI_RUNTIME_ROUTER_SHORTLIST_THRESHOLD` / `TOP_K` | `12` / `8` | 触发两阶段意图路由初筛的候选阈值与截断 Top-K |

### 7.4 三端自动化回归验证命令

每次修改 AI 子系统后，建议执行以下三端全量校验（均应零错误通过）：

```powershell
# 1. Java 控制面 + API 单元测试与 Checkstyle 规范检查
mvn -pl baosys-ai/baosys-ai-api,baosys-ai/baosys-ai-service test checkstyle:check

# 2. Python 执行面全量 pytest（本机有 uv 时直接 uv run pytest；无本机 Python 时使用容器镜像）
docker run --rm -v "D:\bbcdabao\q-github\baosys\baosys-ai-runtime:/app:ro" -w /app `
  baosys-ai-runtime-baosys-ai-runtime:latest sh -c `
  "pip install -q pytest pytest-asyncio && python -m pytest -v -o cache_dir=/tmp/pytest_cache"

# 3. 前端 Lint、TypeScript 校验与生产构建（含公共悬浮助手消费端校验）
npm.cmd --prefix baosys-ai-ui run lint
npm.cmd --prefix baosys-ai-ui run build
npm.cmd --prefix baosys-manager-ui run build
```

### 7.5 常见故障排查速查

| 现象 | 常见原因 | 排查与解决 |
| :--- | :--- | :--- |
| 菜单或右下角悬浮助手不可见 | 账号未授予 `AI` 或 `AI:chat:use` 权限 | 在 `baosys-manager` 授予对应权限后重新登录刷新 JWT |
| 对话 / Dry-Run / RAG 报 `503` 或 `401` | `baosys-ai-runtime` 未启动或两端 `AI_RUNTIME_INTERNAL_TOKEN` 不一致 | 访问 `http://127.0.0.1:5050/health`（本地）核对存活与 `checkpointerBackend`，并比对两端 Token |
| 对话流式气泡整段卡住后一次性出现 | 反向代理开启了响应缓冲 | 确认 Nginx `/api/baosys-ai/` 配置了 `proxy_buffering off;` |
| 接口模板存在但聊天时未触发 | 该接口尚未生成并发布对应的可视化工作流，或当前用户缺少接口声明的业务权限 | 在接口模板列表点击「生成工作流」并在画布发布；检查用户是否持有目标权限 |
| 挂起确认提示 `AI_409_302` | 会话挂起态超过 10 分钟 TTL 过期 | 正常防脑裂保护，重新发起指令即可（后端已自动清理旧断点与密码箱） |
| 上传大文件后文档暂时处于 `INDEXING` | 文件上传采用虚拟线程后台异步切分与向量化 | 等待前端每 2.5 秒自动轮询刷新为 `READY`；若变 `FAILED`，鼠标悬浮状态标签查看详细错误原因 |
| 知识库召回偏弱或仅走词法召回 | 未启用 `EMBEDDING` 模型或 PostgreSQL 未装 `pgvector`/`pg_trgm` | 在「模型中心」启用 `EMBEDDING`（可选 `RERANK`）并点击文档「重建索引」；生产建议切至 `pgvector/pgvector:pg17` 镜像 |
