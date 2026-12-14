<div align="center">
  <img src="docs/assets/banner-zh.svg" alt="BaoSys 多子系统平台底座" width="100%" />

  <br /><br />

  [![Java](https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](pom.xml)
  [![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-6DB33F?style=flat-square&logo=springboot&logoColor=white)](pom.xml)
  [![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2026.0.0-6DB33F?style=flat-square&logo=spring&logoColor=white)](pom.xml)
  [![Vue](https://img.shields.io/badge/Vue-3.5%20%2B%20Arco%20Design-4FC08D?style=flat-square&logo=vuedotjs&logoColor=white)](baosys-manager-ui/package.json)
  [![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17%20%2B%20Flyway-4169E1?style=flat-square&logo=postgresql&logoColor=white)](docs/modules/manager/database_design.md)
  [![OAuth 2.1](https://img.shields.io/badge/OAuth%202.1-PKCE%20S256-165DFF?style=flat-square)](docs/modules/manager/auth_and_session.md)
  [![CI/CD](https://img.shields.io/badge/Single--Server%20CI%2FCD-Jenkins%20%2B%20Docker-D24939?style=flat-square&logo=jenkins&logoColor=white)](cicd/README.md)

  <p>
    <strong>一个面向个人开发者与小团队的多子系统平台底座</strong><br />
    集中账号、共享登录、两级权限与会话审计 · 独立子系统接入规范 · 单机一键 CI/CD 自动化交付
  </p>

  <p>
    <strong>简体中文</strong> ·
    <a href="README.en.md">English</a> ·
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
| **🧩 多子系统统一底座** | 系统目录（[baosys-systems.yml](baosys-systems.yml)）集中登记子系统编码、前缀与权限；共享登录自动回跳目标页或展示已授权系统树 |
| **🔐 生产级两级安全模型** | 网关校验「能否进入子系统（如 `MGR`/`DEMO`）」与 CSRF，业务服务通过 `@PreAuthorize` 校验接口权限、通过 `JwtAccountId` 隔离数据归属；内置 OAuth 2.1（强制 PKCE `S256`）与 RS256 JWKS |
| **🧱 严格隔离的工程边界** | Reactive 网关（`baosys-common-gateway`）与 Servlet 资源服务（`baosys-common-resource`）零耦合互斥，附带自动化依赖隔离脚本与最小第二子系统样例 [examples/notes/](examples/notes/README.md) |
| **🚀 一台服务器搞定 CI/CD + 运行环境** | 独立自包含的 [cicd/](cicd/README.md) 安装包，支持 **Webhook 推送** 与 **SCM 定时轮询** 双触发、目录级 Docker 命名空间多套隔离、前置目录/端口检查、可选内置 PostgreSQL 17、版本化本地镜像与一键秒级回滚 |
| **🎨 开箱即用的现代化前端基线** | Vue 3 + TypeScript + Arco Design + 共享包 `@baosys/common-ui`（内置跨标签页并发刷新协调、中英文切换、亮/暗色主题与 [前端开发规范](docs/frontend-conventions.md)） |

> [!NOTE]
> **清晰的项目边界**：BaoSys 保持小而精的工程起点，当前权限直接分配给账号，尚未内置角色（RBAC）、组织机构与多租户；系统配置页目前为界面骨架。需要复杂组织模型时，可在清晰的分层结构上按业务直接扩展。

---

## 🖼️ 界面预览

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/login-light.png" alt="共享登录页（亮色）" /><br />
      <sub><b>统一共享登录页</b> · 支持目标页回跳、中英文与亮/暗色切换</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/users-light.png" alt="用户与多子系统权限管理" /><br />
      <sub><b>用户与多子系统权限管理</b> · 账号启停、多平台标签与权限分配</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/sessions-dark.png" alt="登录会话管理（暗色主题）" /><br />
      <sub><b>登录会话管理与强制下线（暗色主题）</b> · 查看有效会话并即时撤销</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/systems-light.png" alt="已授权子系统与细粒度权限树" /><br />
      <sub><b>已授权子系统目录树</b> · 直观区分「系统入口权限」与「接口操作权限」</sub>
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

    subgraph SUB["独立业务子系统（如 examples/notes）"]
        SWeb["baosys-notes-web<br/>WebFlux 网关 · SPA 托管<br/>校验入口权限 DEMO / CSRF"]
        SSvc["baosys-notes-service<br/>@PreAuthorize 校验 DEMO:*:*<br/>JwtAccountId 隔离数据归属"]
        SDB[("PostgreSQL<br/>独立 schema: notes")]
        SWeb -->|Bearer JWT| SSvc
        SSvc --> SDB
    end

    Browser --> Nginx
    Nginx -->|"/baosys-manager/*<br/>/api/baosys-manager/*"| MWeb
    Nginx -->|"/baosys-manager/oauth2/*<br/>/.well-known/*"| MSvc
    Nginx -->|"/baosys-notes/*<br/>/api/baosys-notes/*"| SWeb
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

# 3. 一键启动 Manager Service + Manager Web（自动生成本地签名密钥并初始化默认管理员 admin / LocalAdmin123!）
.\startup.bat       # Windows
# bash startup.sh   # Linux / macOS
```

启动完成后访问 `http://localhost:8080/baosys-manager/` 即可体验完整后台管理界面。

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

    GW --> MWEB["baosys-manager-web / baosys-notes-web"]
    RES --> MSVC["baosys-manager-service / baosys-notes-service"]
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
| `baosys-common-ui` | 前端共享 TypeScript 包 `@baosys/common-ui`（认证协调、请求封装、布局、多语言与主题） |
| `baosys-manager/baosys-manager-api` | Manager 接口契约与 DTO |
| `baosys-manager/baosys-manager-service` | 用户与权限管理、OAuth 2.1 认证中心、会话审计与数据库访问（默认 `9090`） |
| `baosys-manager-web` | API 网关与前端静态资源宿主（默认 `8080`） |
| `baosys-manager-ui` | Vue 3 管理端（开发服务器默认 `5173`） |
| `examples/notes` | 可选构建（`-Pexamples`）的最小第二子系统样例（API/Service/Web/UI），系统编码 `DEMO` |
| `cicd` | 独立自包含的单机 Jenkins CI/CD + 运行环境一键部署包（推送/轮询双触发、可选内置 PostgreSQL 与 Nginx 路径路由） |

</details>

---

## 📚 文档导航

| 分类 | 文档 | 说明 |
| :--- | :--- | :--- |
| **🚀 部署与上手** | **[单机 CI/CD 一键部署](cicd/README.md)** | 一台 Linux 服务器搭建 Jenkins + 本机运行环境、推送/轮询配置与秒级回滚 |
| | [启动与部署](docs/development.md) | 本地开发启动、签名密钥准备、Nginx 公网 HTTPS 与端到端回归测试 |
| | [环境变量配置说明](docs/environment-variables.md) | 后端、系统目录、前端构建与测试的全部环境变量速查 |
| **🧩 扩展与接入** | **[新子系统接入规范](docs/subsystem-integration-guide.md)** | 新增独立业务子系统的完整改动清单、权限/安全/前端/代理规范与验收标准 |
| | [最小第二子系统样例](examples/notes/README.md) | 可运行的 `DEMO` 笔记子系统完整参考实现（`-Pexamples`） |
| | [系统目录配置](baosys-systems.yml) | 查看子系统编码、入口地址与权限目录定义方式 |
| **🏛️ 架构与规范** | [系统总体架构与路径约定](docs/architecture/system_architecture.md) | 模块职责、依赖图、HTTP 路径模型与全平台保留路径速查（API/OAuth2.1/Actuator） |
| | [系统设计](docs/system.md) | 请求链路、认证授权、接口与数据库总览 |
| | [公共基础设施](docs/shared-infrastructure.md) | SPA 托管、稳定账户 ID、前端认证协调、日志与运维基线 |
| | [Maven 依赖边界](docs/architecture/dependency-boundaries.md) | 模块分层方向、依赖声明原则与隔离验证方法 |
| | [开发约定](docs/conventions.md) & [前端开发规范](docs/frontend-conventions.md) | 后端分层、数据库迁移规范与前端 Store / UI 约定 |
