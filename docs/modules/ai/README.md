# 🤖 BaoSys AI 智能中台（`baosys-ai`）

> 📖 **完整工程与架构落地文档**：想系统了解双核架构、LangGraph 主图、8 种 DAG 节点、RAG 管线、14 张表设计、安全防线及部署排错，请直接阅读 👉 **[BaoSys AI 子系统落地全景与工程指南](./implementation-guide.md)**。

> **一句话给所有业务系统装上“能听、会问、敢执行、会说话”的 AI 大脑。**<br />
> 无需为每个后台重写 Agent 胶水代码：在界面上配置好接口模板，任何子系统的 REST API 立刻变成**可语音交互、可多轮引导补参、带权限隔离与审计留痕的智能工作流**。

---

## 🌟 它能带来什么体验？

传统后台操作需要“找菜单 → 点新建 → 填一堆表单 → 查列表 → 找记录 → 点确认”。
接入 **`baosys-ai`（系统编码 `AI`）** 后，在 BaoSys 任意子系统右下角点开 **「AI 助手」**，或者打开专属 AI 工作台，直接说话或打字就行：

### 场景一：多轮反问引导创建账户（密码零暴露）

```text
👤 用户（语音）：“帮我建个测试账号”
🤖 AI 助手（语音播报）：
   “好的，我们来创建系统账户。请先告诉我账户登录名是什么？”
   [槽位进度：0/3 · 账户名 · 密码 · 显示名称]

👤 用户（语音）：“叫 demo_ops，显示名叫运维测试”
🤖 AI 助手（语音播报）：
   “已收到账户名 demo_ops 和显示名运维测试。接下来请在下方的安全密码框中输入初始密码。”
   [弹出原生密码掩码安全输入卡 🔒 —— 密码直入内存 AES-GCM 保险箱，不发给大模型、不落库、不进日志]

👤 用户：[在安全输入框输入密码并确认]
🤖 AI 助手（展示执行确认卡 ⚠️）：
   “即将创建账户 demo_ops（显示名：运维测试），确认执行吗？”
   [确认执行]  [取消]

👤 用户：[点击确认 / 说“确认”]
🤖 AI 助手（语音播报）：
   “账户 demo_ops 已创建成功！初始密码已从临时保险箱即时销毁。”
```

> 💡 **智能纠错闭环**：如果后台返回 `409` 账号名已存在，状态机会自动保留已收集的密码与显示名，仅回退重问「账户名」，无需重头再来。

### 场景二：联动查询 + 消歧快选 + 高危踢下线

```text
👤 用户（语音）：“看看现在谁在线，把 demo_ops 踢下线”
🤖 AI 助手：
   1. 自动先调用「查询在线会话」接口获取候选会话列表
   2. 若命中多条会话，自动弹出「候选快选卡」让你一键点选目标会话
   3. 弹出高危操作确认卡，经确认后调用「撤销会话」接口并语音播报结果
```

---

## 🔥 五大核心亮点

### 1. 🎛️ 任意 AI 模型热插拔，不锁死任何厂商
- **开箱即配阿里云百炼（通义千问全家桶）**：原生深度适配 `qwen-plus`（对话理解）、`qwen3-asr-flash`（语音识别）、`qwen3-tts-flash`（语音合成），支持在模型管理页直接**测试连接**与**一键试听音色**。
- **全面兼容 OpenAI 协议生态**：在前端页面即可增删改查任意模型供应商（通义千问、DeepSeek、OpenAI、本地部署的 Ollama / vLLM 等），随时切换默认模型，无需重启服务。
- **三级灵活路由**：支持「模板指定模型 → 对话临时模型 → 全局默认模型」三级路由，不同任务按成本与精度自由选型。
- **密钥加密存储**：所有 API Key 经 **AES-256-GCM** 加密落库，界面永不明文回显。

### 2. 🧩 可视化多 RESTful 接口工作流编排与对话交互小组件（零代码接入）
无需写一行编排代码，在 **`baosys-ai-ui` → 接口模板** 中通过 **4-Tab 可视化编排器** 即可把单个或多个后台 REST 接口编排为受控工作流：
- **基础与意图**：定义模板名称、触发示例语句、目标服务与所需业务权限编码；
- **REST 接口与多步编排**：支持单接口或**多步 RESTful 接口顺序编排**，每步可独立选择目标服务、使用纯数据占位符 `{{slotKey}}` 安全组装请求，并通过 `outputMappings` 提取上游响应变量传递给后续步骤，支持条件跳过与失败策略；
- **槽位与交互小组件**：可视化编排槽位采集顺序、反问话术、校验规则与**对话辅助输入小组件**（密码安全框、单选胶囊、下拉/多选、**支持动态 REST 数据源的分组权限树 `TREE_SELECT`**、开关、日期时间与**微表单 `MINI_FORM`**）；
- **确认、回退与沙箱调试**：支持高危执行前摘要确认卡（支持逐项点击修改回退）、业务错误码自动回退、结果 JSONPath 提取与**多步沙箱在线调试（Dry-Run）**；内置一键导入 5 套 Manager 演示工作流（含动态权限树建号与 2 步建号核验流程）。

### 3. 🎙️ 真双向语音交互（零 FFmpeg、自带浏览器兜底）
- **说得出**：前端内置原生 `AudioContext` 录音管线，浏览器内直接转码为标准 **16kHz 单声道 WAV**，零第三方二进制依赖；后端无缝对接通义千问 `qwen3-asr-flash` 与 OpenAI Whisper。
- **听得清**：回答流式返回并自动按句切分预取合成，TTS 语音队列流畅播报（自动清洗 Markdown 与代码块，播报更自然）。
- **不断链**：未配置云端 ASR/TTS 模型时，自动平滑降级为浏览器原生 `SpeechRecognition` 与 `speechSynthesis`，开箱就能玩。

### 4. 🛡️ 企业级两级权限隔离与全链路安全
`baosys-ai` 不是绕过权限的“超级后门”，而是严格遵循 BaoSys 安全基座的受控智能体：
- **权限前置过滤**：LLM 在意图识别阶段**只能看到当前登录用户拥有权限的接口模板**，无权接口彻底隐身。
- **JWT 原样透传**：调用目标业务接口时，原样透传当前用户的 Bearer JWT，由目标服务的 `@PreAuthorize` 再次独立鉴权。
- **敏感密码保险箱**：标记为 `PASSWORD` 的槽位仅走独立加密通道进入内存 **AES-GCM 保险箱（10 分钟 TTL）**，**绝不发送给大模型、绝不写入数据库消息表、绝不输出日志**，执行完成或取消后即刻销毁。
- **防 SSRF 与全量审计**：所有下游调用必须命中管理员登记的目标服务白名单；每次真实调用自动落库脱敏审计日志（操作人、模板、耗时、状态码、TraceId）。

### 5. 🌐 一次接入，全平台子系统共享悬浮助手
- 公共前端包 `@baosys/common-ui/ai` 内置全局悬浮助手组件 `<BaoAiAssistant />`，并已默认集成在公共布局 `RoutedAdminLayout` 中。
- 只要用户持有 `AI` 与 `AI:chat:use` 权限，在 **`baosys-manager`**、**`examples/notes`** 或你未来新建的**任意业务子系统**页面右下角，都会自动浮现 **「AI 助手」** 入口——**宿主子系统零侵入、零额外配置**。

---

## 🏗️ 全链路工作原理

```mermaid
flowchart LR
    User["👤 用户（任意子系统悬浮助手 / AI 工作台）<br/>🎙️ 语音说话 或 ⌨️ 文字输入"]
    ASR["🎧 语音识别（ASR）<br/>通义 qwen3-asr-flash / Whisper / 浏览器兜底"]
    Guard["🛡️ 权限前置过滤器<br/>按当前用户 JWT 权限筛选可见模板"]
    Engine["🧠 对话状态机与模型路由<br/>意图识别 → 缺失槽位反问 → 消歧 → 二次确认"]
    Vault["🔒 内存安全保险箱<br/>PASSWORD 字段 AES-GCM 隔离，不经 LLM"]
    Exec["⚡ 安全模板渲染与下游执行器<br/>白名单防 SSRF · 透传用户 Bearer JWT"]
    Target["🧩 任意 BaoSys 业务子系统<br/>baosys-manager / 你的新子系统"]
    TTS["🔊 分句语音合成（TTS）<br/>通义 qwen3-tts-flash / OpenAI / 浏览器兜底"]
    Audit[("📜 脱敏调用审计<br/>PostgreSQL schema: ai")]

    User --> ASR --> Guard --> Engine
    User -.->|敏感密码独立通道| Vault
    Engine -->|引导反问 / 确认卡| User
    Engine -->|槽位齐全且已确认| Exec
    Vault -->|组装请求并即焚| Exec
    Exec -->|Bearer JWT| Target
    Exec --> Audit
    Target -->|JSON 结果提取与润色| TTS --> User
```

---

## ⚡ 3 分钟快速体验

### 第 1 步：编译并同时启动 Manager 与 AI 子系统

前置环境与 [根目录 README](../../../README.md#-5-分钟快速上手) 一致（JDK 25、Maven 3.9+、Node.js `>=22.4.0`、PostgreSQL 17）。

```powershell
# 1. 编译打包全部模块（包含 baosys-manager 与 baosys-ai，产物输出至根目录 out/）
mvn verify -DskipTests

# 2. 一键自动拉起 out/ 目录下的全部服务（含 Manager 9090/8080 与 AI 9092/8082；也可按需传参指定 JAR）
.\startup.bat
```

| 模块 | 默认端口 | 路径入口 / 说明 |
| :--- | :---: | :--- |
| `baosys-manager-service` | `9090` | 认证中心与用户管理服务 |
| `baosys-manager-web` | `8080` | `http://localhost:8080/baosys-manager/` |
| `baosys-ai-service` | `9092` | AI 控制面与安全网关（模型、模板、工作流、知识库、语音、密码保险箱与审计，独立 PG schema `ai`） |
| `baosys-ai-runtime` | `5050`（本地） / `9093`（生产容器内网） | Python LangGraph 执行面（对话主图、DAG 工作流与向量 RAG；`startup.bat` 自动按 `.venv`/`uv`/Docker 联动拉起） |
| `baosys-ai-web` | `8082` | `http://localhost:8082/baosys-ai/` |
| `baosys-ai-ui`（开发模式） | `5175` | `npm --prefix baosys-ai-ui run dev` |

> 💡 生产环境通过 [docs/nginx-path-routing.conf](../../nginx-path-routing.conf) 同源挂载 `/baosys-manager/` 与 `/baosys-ai/`，Manager 页面右下角的悬浮助手即可直接与 `/api/baosys-ai/` 同源通信；本地开发时 `baosys-manager-ui`（`5173`）的 Vite 代理已预置 `/api/baosys-ai` → `http://localhost:8082`。

### 第 2 步：在 AI 工作台完成一次性配置

打开 `http://localhost:8082/baosys-ai/`（使用管理员账号 `admin / LocalAdmin123!` 登录，确保账号已授予 `AI` 及所需子权限）：

1. **配置模型**：进入 **「模型中心」**，添加或编辑阿里云百炼模型（填写 DashScope API Key，配置 `qwen-plus` / `qwen3-asr-flash` / `qwen3-tts-flash`），点击 **「测试连接」** 和 **「试听音色」** 验证畅通。
2. **登记目标服务白名单**：进入 **「目标服务」**，新增或确认 `MGR` 服务指向 `http://localhost:8080`（与预置模板路径 `/api/baosys-manager/v1/...` 匹配；也可登记你自己的任意业务子系统）。
3. **一键导入演示模板**：进入 **「接口模板」**，点击 **「一键导入 Manager 演示工作流」**，即刻启用 5 套完整工作流模板（查询用户、动态权限树创建账户、查询在线会话、联动踢下线会话、微表单建号并核验详情 2 步 REST 工作流）。

### 第 3 步：开始语音控制！

- 直接在 `baosys-ai` 的 **「智能对话」** 工作台点击麦克风说话，或输入文字体验；
- 打开 `baosys-manager` 任意后台页面，点击右下角 **「AI 助手」** 悬浮球，体验跨子系统全局语音操作！

---

## 🧩 接入你自己的业务子系统

只需要 **2 步配置，0 行代码**：

1. 在 `baosys-ai` → **「目标服务」** 登记你的新子系统服务基址（如 `http://localhost:9091/baosys-notes`）；
2. 在 `baosys-ai` → **「接口模板」** 新增模板，填好接口路径、槽位反问流程与所需权限编码（如 `DEMO:note:create`），用「在线调试」测通后启用。

保存瞬间，所有拥有该权限的用户就可以在任意页面直接用语音或自然语言驱动你的新子系统接口。

---

## 📦 模块、权限与配置速查

### 模块组成
- `baosys-ai/baosys-ai-api`：DTO、枚举与 REST 接口契约（零 Spring/Web 依赖）
- `baosys-ai/baosys-ai-service`：纯 Servlet MVC 控制面与安全网关（模型中心、模板/工作流/知识库管理、密码保险箱、受控下游执行器、ASR/TTS 适配、脱敏审计、Flyway `ai` schema 迁移）
- `baosys-ai-runtime`：Python FastAPI + LangGraph 执行面（顶层主图、两阶段意图路由、模板子图、可视化 DAG 工作流编译执行、企业知识库解析与向量混合检索、PostgreSQL Checkpointer）
- `baosys-ai-web`：纯 WebFlux 网关与 SPA 宿主（强制校验 `AI` 入口权限与 `BAOSYS-AI-XSRF-TOKEN` CSRF）
- `baosys-ai-ui`：Vue 3 + Arco Design 前端工作台与编排中心
- `baosys-common-ui/src/ai`：全平台共享的 `<BaoAiAssistant />` 悬浮语音助手组件

### 权限清单（定义于 [baosys-systems.yml](../../../baosys-systems.yml)）

| 权限编码 | 作用说明 |
| :--- | :--- |
| `AI` | 进入 AI 智能中台及全局悬浮助手的系统级入口权限 |
| `AI:chat:use` | 使用智能对话、语音识别（ASR）与语音播报（TTS） |
| `AI:model:list` / `AI:model:manage` | 查看与管理/测试 LLM / ASR / TTS 模型配置 |
| `AI:service:list` / `AI:service:manage` | 查看与管理允许调用的下游目标服务白名单 |
| `AI:template:list` / `create` / `update` / `delete` / `test` | 增删改查、启停与沙箱调试接口工作流模板 |
| `AI:audit:list` | 查看全链路脱敏接口调用审计日志 |

### 环境变量与进阶配置
- 密钥加密主密钥（`BAOSYS_AI_CRYPTO_MASTER_KEY`）、模型超时、语音上传上限与代理配置，详见 **[环境变量配置说明（第 8 节）](../../environment-variables.md)**。
- 如需查看如何接入更多独立子系统，请参考 **[新子系统接入规范](../../subsystem-integration-guide.md)**。
