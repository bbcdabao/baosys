<div align="center">
  <img src="docs/assets/banner-zh.svg" alt="BaoSys 多子系统平台底座" width="100%" />

  <br /><br />

  [![Java](https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](pom.xml)
  [![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-6DB33F?style=flat-square&logo=springboot&logoColor=white)](pom.xml)
  [![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2026.0.0-6DB33F?style=flat-square&logo=spring&logoColor=white)](pom.xml)
  [![Vue](https://img.shields.io/badge/Vue-3.5%20%2B%20Arco%20Design-4FC08D?style=flat-square&logo=vuedotjs&logoColor=white)](baosys-manager-ui/package.json)
  [![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17%20%2B%20Flyway-4169E1?style=flat-square&logo=postgresql&logoColor=white)](docs/modules/manager/database_design.md)
  [![OAuth 2.1](https://img.shields.io/badge/OAuth%202.1-PKCE%20S256-165DFF?style=flat-square)](docs/modules/manager/auth_and_session.md)
  [![AI Hub](https://img.shields.io/badge/AI%20Hub-Voice%20%2B%20Workflow-722ED1?style=flat-square)](docs/modules/ai/README.md)
  [![CI/CD](https://img.shields.io/badge/Single--Server%20CI%2FCD-Jenkins%20%2B%20Docker-D24939?style=flat-square&logo=jenkins&logoColor=white)](cicd/README.md)

  <p>
    <strong>一个面向个人开发者与小团队的多子系统平台底座</strong><br />
    集中账号、共享登录、两级权限与会话审计 · 全平台 AI 语音智能中台 · 独立子系统接入规范 · 单机一键 CI/CD
  </p>

  <p>
    <strong>简体中文</strong> ·
    <a href="README.en.md">English</a> ·
    <a href="#-新特性全平台-ai-语音智能中台baosys-ai">AI 智能中台</a> ·
    <a href="#-界面预览">界面预览</a> ·
    <a href="#-系统架构与两级权限">系统架构</a> ·
    <a href="#-单机一键-cicd-与运行环境">单机 CI/CD</a> ·
    <a href="#-5-分钟快速上手">快速上手</a> ·
    <a href="#-文档导航">文档导航</a>
  </p>
</div>

---

## ✨ 为什么选择 BaoSys？

当你陆续开发管理后台、任务平台和各种内部工具时，往往不得不在每个新系统里重复搭建账号、登录、权限、会话管理和发布脚本。

**BaoSys** 将账号、认证中心、权限目录与会话审计集中到 **Manager**，同时用清晰的公共底座和接入规范，让每一个后续业务子系统都能**独立开发、独立数据库、独立部署**，又能共享同一套登录态与统一入口。

| 核心能力 | 解决什么问题 |
| :--- | :--- |
| **🤖 全平台 AI 语音智能中台（NEW）** | 内置独立子系统 **[baosys-ai](docs/modules/ai/README.md)**：前端可视化配置接口模板与多轮反问工作流，任意大模型热插拔（原生适配通义千问全家桶 + OpenAI 协议生态），**说句话即可安全调用任意子系统接口并语音播报结果**，自带全局悬浮助手零侵入赋能所有业务页面 |
| **🧩 多子系统统一底座** | 系统目录（[baosys-systems.yml](baosys-systems.yml)）集中登记子系统编码、前缀与权限；共享登录自动回跳目标页或展示已授权系统树 |
| **🔐 生产级两级安全模型** | 网关校验「能否进入子系统（如 `MGR`/`AI`/`DEMO`）」与 CSRF，业务服务通过 `@PreAuthorize` 校验接口权限、通过 `JwtAccountId` 隔离数据归属；内置 OAuth 2.1（强制 PKCE `S256`）与 RS256 JWKS |
| **🧱 严格隔离的工程边界** | Reactive 网关（`baosys-common-gateway`）与 Servlet 资源服务（`baosys-common-resource`）零耦合互斥，附带自动化依赖隔离脚本与最小第二子系统样例 [examples/notes/](examples/notes/README.md) |
| **🚀 一台服务器搞定 CI/CD + 运行环境** | 独立自包含的 [cicd/](cicd/README.md) 安装包，支持 **Webhook 推送** 与 **SCM 定时轮询** 双触发、目录级 Docker 命名空间多套隔离、前置目录/端口检查、可选内置 PostgreSQL 17、版本化本地镜像与一键秒级回滚 |
| **🎨 开箱即用的现代化前端基线** | Vue 3 + TypeScript + Arco Design + 共享包 `@baosys/common-ui`（内置全局 AI 悬浮助手、跨标签页并发刷新协调、中英文切换、亮/暗色主题与 [前端开发规范](docs/frontend-conventions.md)） |

> [!NOTE]
> **清晰的项目边界**：BaoSys 保持小而精的工程起点，当前权限直接分配给账号，尚未内置角色（RBAC）、组织机构与多租户；系统配置页目前为界面骨架。需要复杂组织模型时，可在清晰的分层结构上按业务直接扩展。

---

## 🤖 新特性：全平台 AI 语音智能中台（`baosys-ai`）

> **“别再点菜单填表单了——开口说句话，AI 帮你反问补齐参数、安全调通后台接口，再把结果念给你听。”**

每个新业务系统都想加 AI 助手，但从头写意图识别、多轮追问、语音转写、权限控制和接口编排太耗精力？
现在，BaoSys 原生内置了全局智能接入子系统 **`baosys-ai`（系统编码 `AI`）**——**配置一次接口模板，全平台所有子系统瞬间拥有受控的语音 AI 操作能力**：

```text
🎙️ 你说：“帮我建个账号”
🤖 AI 反问：“好的，请告诉我账户登录名和显示名称？”          ← 自动按可视化工作流逐项引导补参
🔒 敏感保护：弹出独立密码掩码输入框                          ← 密码直入内存 AES-GCM 保险箱，不经大模型、不落库
⚠️ 确认执行：展示参数摘要卡，确认后透传你的 JWT 调用后台接口  ← 严格沿用两级权限，无权接口对 AI 完全不可见
🔊 语音播报：“账户 demo_ops 已创建成功，临时密码已自动销毁。” ← 流式分句 TTS 播报，同时写入脱敏调用审计
```

| 你会爱上的 4 个硬核特性 | 说明 |
| :--- | :--- |
| **🧩 可视化 LangGraph 工作流编排** | 基于 `@vue-flow/core` + Dagre 智能排版的专业画布，提供 **8 类积木节点**（大模型、知识库、条件分支、人机安全交互、受控 HTTP 接口、子工作流等）、**上游变量一键插入**、**可视化 `IF/ELSE` 条件构建器**、**可恢复中断的交互式沙箱调试台（Dry-Run）** 与不可变版本回滚；支持接口连接器**一键生成标准可视化工作流** |
| **🎛️ 多模型热插拔与快慢分层** | 原生深度适配**阿里云百炼（通义千问 `qwen-plus` / `qwen-turbo` / `qwen3-asr-flash` / `qwen3-tts-flash`）**，同时兼容 OpenAI 协议生态（DeepSeek / OpenAI / Ollama / vLLM）；支持 5 类模型、AES-256-GCM 密钥加密、自动快慢模型分流与一键连通性测试 |
| **📚 权限隔离知识库 + 双向语音** | 单一 PostgreSQL 17 底座支持 `pgvector` + `pg_trgm` 中文混合检索、多轮追问溯源与大文件虚拟线程异步入库；内置零 FFmpeg 浏览器 WAV 录音与分句流式 TTS（未配云端语音时自动降级浏览器原生语音） |
| **🌐 全平台流式悬浮助手零侵入** | `@baosys/common-ui/ai` 已默认集成至公共布局，拥有 `AI:chat:use` 权限的用户在 **Manager 或任意新子系统右下角** 均可随时唤起 SSE 真流式 AI 助手（自动感知页面上下文、支持引用溯源与密码安全直传） |

👉 **想看业务全景介绍与工程落地细节？请阅读专属文档：[《BaoSys AI 业务详细介绍》](docs/modules/ai/README.md) · [《落地详细说明与工程指南》](docs/modules/ai/implementation-guide.md)**

---

## 🖼️ 界面预览

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-workflow-editor-light.png" alt="可视化 AI 工作流编排画布" /><br />
      <sub><b>可视化 AI 工作流编排画布</b> · 8 类积木节点、Dagre 智能排版、上游变量一键插入与受控业务接口</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-workflow-condition-light.png" alt="可视化 IF/ELSE 条件分支构建器" /><br />
      <sub><b>可视化 IF / ELSE 条件分支</b> · 零手写表达式、默认兜底分支与交互式沙箱调试</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-templates-light.png" alt="接口模板与一键生成工作流" /><br />
      <sub><b>接口连接器与一键生成工作流</b> · 多步 REST 编排、风险分级与一键转为可视化工作流</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-chat-light.png" alt="AI 智能对话与语音工作台" /><br />
      <sub><b>AI 智能对话与语音工作台</b> · SSE 真流式交互、意图澄清卡、知识库溯源与双向语音</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/users-light.png" alt="用户权限管理与全局 AI 悬浮助手" /><br />
      <sub><b>多子系统用户权限 &amp; 全局 AI 悬浮助手</b> · 账号多平台授权，右下角悬浮助手零侵入赋能</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/systems-light.png" alt="已授权子系统目录树" /><br />
      <sub><b>已授权子系统目录树</b> · 直观区分「后台管理 / AI 智能中台」系统入口与细粒度操作权限</sub>
    </td>
  </tr>
</table>

---

## 🏗️ 系统架构与两级权限

BaoSys 采用**同源按路径路由 + 两级权限解耦**设计：浏览器通过统一域名/端口访问所有子系统，各子系统拥有独立的前端路径、独立 API 前缀和独立数据库 Schema，绝不直连 Manager 数据库。

```mermaid
flowchart LR
    Browser["🌐 浏览器 / 第三方 OAuth 客户端"]
    Nginx["🔀 Nginx 统一入口<br/>按路径分发 · 清洗可信代理头"]

    subgraph MGR["Manager 平台核心（认证中心 + 后台管理）"]
        MWeb["baosys-manager-web<br/>WebFlux 网关 · SPA 托管<br/>校验入口权限 MGR / CSRF"]
        MSvc["baosys-manager-service<br/>OAuth 2.1 / OIDC · JWKS<br/>@PreAuthorize 校验 MGR:*:*"]
        MDB[("PostgreSQL<br/>schema: manager")]
        MWeb -->|Bearer JWT| MSvc
        MSvc --> MDB
    end

    subgraph AI["AI 智能中台（全局语音与工作流编排）"]
        AWeb["baosys-ai-web<br/>WebFlux 网关 · SPA 托管<br/>校验入口权限 AI / CSRF"]
        ASvc["baosys-ai-service<br/>模型路由 · 槽位工作流 · ASR/TTS<br/>透传用户 Bearer JWT 调用下游"]
        ADB[("PostgreSQL<br/>独立 schema: ai")]
        AWeb -->|Bearer JWT| ASvc
        ASvc --> ADB
    end

    subgraph SUB["更多独立业务子系统（如 examples/notes）"]
        SWeb["baosys-notes-web<br/>WebFlux 网关 · SPA 托管<br/>校验入口权限 DEMO / CSRF"]
        SSvc["baosys-notes-service<br/>@PreAuthorize 校验 DEMO:*:*<br/>JwtAccountId 隔离数据归属"]
        SDB[("PostgreSQL<br/>独立 schema: notes")]
        SWeb -->|Bearer JWT| SSvc
        SSvc --> SDB
    end

    Browser --> Nginx
    Nginx -->|"/baosys-manager/*<br/>/api/baosys-manager/*"| MWeb
    Nginx -->|"/baosys-manager/oauth2/*<br/>/.well-known/*"| MSvc
    Nginx -->|"/baosys-ai/*<br/>/api/baosys-ai/*"| AWeb
    Nginx -->|"/baosys-notes/*<br/>/api/baosys-notes/*"| SWeb
    ASvc -.->|"透传用户 JWT 执行模板"| MSvc
    ASvc -.->|"透传用户 JWT 执行模板"| SSvc
    AWeb -.->|"拉取公钥 JWKS"| MSvc
    ASvc -.->|"拉取公钥 JWKS"| MSvc
    SWeb -.->|"拉取公钥 JWKS"| MSvc
    SSvc -.->|"拉取公钥 JWKS"| MSvc
```

- **入口权限在网关**：网关校验用户是否持有目标子系统编码（如 `MGR`、`DEMO`），并将共享 HttpOnly Cookie 转为标准 Bearer 令牌透传给下游。
- **操作权限与归属在服务**：资源服务通过 `@PreAuthorize` 校验细粒度接口权限（如 `DEMO:note:create`），通过 `JwtAccountId.require(jwt)` 读取稳定账户 ID 实现数据归属隔离。
- **离线验签、零业务库耦合**：所有业务子系统仅通过 Manager 发布的公开 JWKS 验签，无需访问或关联 `manager` 数据库表。

---

## 🚀 单机一键 CI/CD 与运行环境

对于没有专职运维的小团队，仓库根目录提供了独立自包含的 **[cicd/](cicd/README.md)** 一键部署包。只需准备**一台 Linux 服务器**，即可同时搭建 **Jenkins 自动化流水线** 与 **BaoSys 应用运行环境**（可选内置 PostgreSQL 17 + Nginx 路径路由）：

```mermaid
flowchart LR
    Dev["👩‍💻 开发者提交代码<br/>Gitea / Gitee / GitHub / GitLab"]
    Push["⚡ Webhook 推送<br/>秒级实时触发"]
    Poll["⏱️ SCM 定时轮询<br/>内网免配 Webhook 兜底"]
    Jenkins["🏗️ Jenkins 容器<br/>JDK 25 + Maven + Vue 3<br/>同 Commit 自动去重"]
    Docker["🐳 版本化本地镜像<br/>保留历史版本支持秒级回滚"]
    Runtime["🖥️ 本机运行环境<br/>baosys-manager + web<br/>Nginx 探活 + 可选 PG 17"]

    Dev -->|有公网 / 内网 Gitea| Push --> Jenkins
    Dev -->|纯内网服务器| Poll --> Jenkins
    Jenkins --> Docker --> Runtime
```

```bash
# 将 cicd/ 目录上传至 Linux 服务器后，先复制并填写 cicd/cicd.env，再执行一键安装（自动装 Docker、生成强密码与签名密钥、起内置 PG 17 与 Jenkins）
cp cicd/cicd.env.example cicd/cicd.env && vi cicd/cicd.env
sudo bash cicd/install-cicd.sh

# 同机部署多套独立环境（以 --install-dir 目录名自动作为 Docker 命名空间、隔离网络与镜像前缀）
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-dev --repo https://gitee.com/your-org/baosys.git --branch dev

# 后续切换仓库/分支或更新 cicd 模板时，使用目标分支的 cicd/（准备好 cicd.env）重新执行 install-cicd.sh 即可
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-cicd --repo https://gitee.com/your-org/baosys.git --branch dev
```

👉 详细配置、Webhook 对接、定时轮询与一键回滚说明见 **[cicd/README.md](cicd/README.md)**。

---

## ⚡ 5 分钟快速上手

### 方式一：单机 Linux 一键自动化部署（推荐小团队直接体验）

直接使用上方 **[cicd/](cicd/README.md)** 脚本，在空白 Ubuntu / Debian / Rocky / CentOS 服务器上即可同时拉起 CI/CD 与应用运行环境，安装完成后访问 `http://<服务器IP>:8080/baosys-manager/`。

### 方式二：本机开发与打包体验

前置环境：JDK 25、Maven 3.9+、Node.js `>=22.4.0`、PostgreSQL 17（或 Docker）。

```powershell
# 1. 启动本地 PostgreSQL 17（已有 PG 时直接建库 app_db 即可跳过）
docker run --name baosys-postgres -e POSTGRES_DB=app_db -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres123456 -p 5432:5432 -d postgres:17-alpine

# 2. 编译打包前后端产物（产物自动收集到根目录 out/）
mvn verify -DskipTests

# 3. 一键启动 out/ 目录下的全部已打包服务（Manager + AI 等；自动生成本地签名密钥并初始化默认管理员 admin / LocalAdmin123!）
.\startup.bat       # Windows（也支持传参只启动指定 JAR，如 .\startup.bat baosys-manager.jar baosys-manager-web.jar）
# bash startup.sh   # Linux / macOS
```

启动完成后访问 `http://localhost:8080/baosys-manager/` 即可体验完整后台管理界面，访问 `http://localhost:8082/baosys-ai/` 即可配置 AI 模型与接口模板（完整本地端口清单见 **[端口总览](docs/ports.md)**，AI 使用流程见 **[AI 智能中台 3 分钟体验指南](docs/modules/ai/README.md#-3-分钟快速体验)**）。

<details>
<summary><b>展开查看：前后端热更新开发模式 & 最小第二子系统样例（examples/notes）</b></summary>

- **前后端分离开发模式**：后端分别启动 `baosys-manager-service`（`9090`）和 `baosys-manager-web`（`8080`），前端执行 `npm --prefix baosys-manager-ui run dev`，访问 `http://localhost:5173/baosys-manager/`（完整环境变量命令见 [docs/development.md](docs/development.md)）。
- **构建可选的第二子系统样例（系统编码 `DEMO`）**：
  ```powershell
  mvn -Pexamples verify -DskipTests
  ```
  详见 [examples/notes/README.md](examples/notes/README.md)。

</details>

---

## 📦 工程组成与模块依赖边界

公共模块严格隔离 WebFlux（网关）与 Servlet MVC（资源服务），任何业务模块都不会引入冲突的 Web 运行时，仓库内置 `node scripts/check-dependency-isolation.cjs --examples` 自动校验依赖边界。

```mermaid
flowchart TB
    API["baosys-common-api<br/>零第三方依赖 · ApiResponse / PageResponse"]
    COMMON["baosys-common<br/>错误码 · TraceId · 执行器 · 密码编码 · 日志与运维基线"]
    SECCORE["baosys-common-security-core<br/>JWT 校验与签发 · 权限转换 · 共享 Cookie · 路径基类"]
    GW["baosys-common-gateway<br/>WebFlux 网关安全 · CSRF · SPA 托管 · 响应式错误处理"]
    RES["baosys-common-resource<br/>MVC 资源服务安全 · JwtAccountId · Servlet 错误处理与异步"]

    API --> COMMON
    COMMON --> GW
    SECCORE --> GW
    COMMON --> RES
    SECCORE --> RES

    GW --> MWEB["baosys-manager-web / baosys-ai-web / baosys-notes-web"]
    RES --> MSVC["baosys-manager-service / baosys-ai-service / baosys-notes-service"]
```

<details>
<summary><b>展开查看全部模块与职责清单</b></summary>

| 模块 | 职责 |
| :--- | :--- |
| `baosys-common-api` | 统一响应（`ApiResponse`）与分页协议（`PageResponse`），零第三方依赖 |
| `baosys-common` | 基础工具、追踪标识、受管执行器、统一 `PasswordEncoder` 与公共运维/日志资源 |
| `baosys-common-security-core` | 跨端共享的 JWT 校验、令牌签发、权限转换、共享 Cookie 常量与公开路径配置基类 |
| `baosys-common-resource` | MVC 资源服务安全（`ResourceSecurityProperties`、`JwtAccountId`）、Servlet 错误处理、请求追踪与异步配置 |
| `baosys-common-gateway` | WebFlux 网关安全（`GatewaySecurityProperties`、CSRF）、响应式错误处理、请求追踪与 SPA 托管 |
| `baosys-common-ui` | 前端共享 TypeScript 包 `@baosys/common-ui`（认证协调、请求封装、布局、全局 AI 悬浮助手、多语言与主题） |
| `baosys-manager/baosys-manager-api` | Manager 接口契约与 DTO |
| `baosys-manager/baosys-manager-service` | 用户与权限管理、OAuth 2.1 认证中心、会话审计与数据库访问（默认 `9090`） |
| `baosys-manager-web` | API 网关与前端静态资源宿主（默认 `8080`） |
| `baosys-manager-ui` | Vue 3 管理端（开发服务器默认 `5173`） |
| `baosys-ai/baosys-ai-api` | AI 智能中台接口契约、DTO 与枚举 |
| `baosys-ai/baosys-ai-service` | AI 控制面与安全网关（模型、接口模板、工作流、知识库、密码保险箱、ASR/TTS 语音与脱敏审计，独立 schema `ai`） |
| `baosys-ai-runtime` | Python FastAPI + LangGraph 执行面（顶层主图、DAG 工作流、向量 RAG 与 Checkpointer，端口见 [docs/ports.md](docs/ports.md)） |
| `baosys-ai-web` | AI 智能中台 WebFlux 网关与前端静态资源宿主 |
| `baosys-ai-ui` | AI 对话工作台、模型中心、可视化工作流与模板编排、知识库及审计前端 |
| `examples/notes` | 可选构建（`-Pexamples`）的最小第二子系统样例（API/Service/Web/UI），系统编码 `DEMO` |
| `cicd` | 独立自包含的单机 Jenkins CI/CD + 运行环境一键部署包（推送/轮询双触发、可选内置 PostgreSQL 与 Nginx 路径路由） |

</details>

---

## 📚 文档导航

| 分类 | 文档 | 说明 |
| :--- | :--- | :--- |
| **🤖 AI 智能中台** | **[BaoSys AI 智能中台（`baosys-ai`）介绍](docs/modules/ai/README.md)** | 语音交互、任意模型热插拔、多步 RESTful 工作流与对话小组件、安全隔离与 3 分钟体验指南 |
| | **[AI 子系统落地全景与工程指南](docs/modules/ai/implementation-guide.md)** | 双核架构全景图、LangGraph 主图与 8 种 DAG 节点、RAG 管线、14 张表设计与排查速查 |
| | **[企业级 AI 助手“双核解耦”架构规划](docs/aiplan/enterprise-ai-architecture.md)** | “业务执行层（手脚）× 企业模型大脑层（认知）”双核解耦蓝图、LUI+GUI 混合交互与演进路线 |
| **🚀 部署与上手** | **[单机 CI/CD 一键部署](cicd/README.md)** | 一台 Linux 服务器搭建 Jenkins + 本机运行环境、推送/轮询配置与秒级回滚 |
| | [启动与部署](docs/development.md) | 本地开发启动、签名密钥准备、Nginx 公网 HTTPS 与端到端回归测试 |
| | **[本地开发与部署端口总览](docs/ports.md)** | 全平台本地调试、Vite 热更新、Python Runtime、中间件与预留端口唯一总表 |
| | [环境变量配置说明](docs/environment-variables.md) | 后端、系统目录、前端构建与测试的全部环境变量速查 |
| **🧩 扩展与接入** | **[新子系统接入规范](docs/subsystem-integration-guide.md)** | 新增独立业务子系统的完整改动清单、权限/安全/前端/代理规范与验收标准 |
| | [最小第二子系统样例](examples/notes/README.md) | 可运行的 `DEMO` 笔记子系统完整参考实现（`-Pexamples`） |
| | [系统目录配置](baosys-systems.yml) | 查看子系统编码、入口地址与权限目录定义方式 |
| **🏛️ 架构与规范** | [系统总体架构与路径约定](docs/architecture/system_architecture.md) | 模块职责、依赖图、HTTP 路径模型与全平台保留路径速查（API/OAuth2.1/Actuator） |
| | [系统设计](docs/system.md) | 请求链路、认证授权、接口与数据库总览 |
| | [公共基础设施](docs/shared-infrastructure.md) | SPA 托管、稳定账户 ID、前端认证协调、日志与运维基线 |
| | [Maven 依赖边界](docs/architecture/dependency-boundaries.md) | 模块分层方向、依赖声明原则与隔离验证方法 |
| | [开发约定](docs/conventions.md) & [前端开发规范](docs/frontend-conventions.md) | 后端分层、数据库迁移规范与前端 Store / UI 约定 |
