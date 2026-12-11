# BaoSys 系统总体架构

**简体中文** | [English](system_architecture.en.md)

本文描述当前仓库的实际模块、调用链和边界。实现依据包括 [根 POM](../../pom.xml)、[Manager 配置](../../baosys-manager/baosys-manager-service/src/main/resources/application.yml) 和 [网关配置](../../baosys-manager-web/src/main/resources/application.yml)。

## 1. 系统上下文

```mermaid
flowchart LR
    User["管理端用户"] --> UI["baosys-manager-ui<br/>Vue SPA"]
    UI -->|"/api/baosys-manager/**"| Gateway["baosys-manager-web<br/>Gateway + SPA Host"]
    Gateway -->|"/baosys-manager/**"| Manager["baosys-manager-service<br/>账户、授权服务器、会话"]
    Manager --> DB[("PostgreSQL / manager schema")]
```

当前可运行闭环由 UI、Manager Web、Manager Service 和 PostgreSQL 组成。默认网关只配置 Manager 路由，没有其他业务子系统路由。默认系统目录仅登记 `MGR`，其他项目按需接入。

## 2. 分层职责

| 层次 | 模块 | 当前职责 |
|---|---|---|
| 前端 | manager-ui | Vue 页面、路由、多语言、内存用户状态、权限展示、Axios 请求、CSRF 获取、401 后单次重试刷新 |
| 接入 | manager-web | API 路由、共享 Cookie/Bearer JWT 认证、按配置执行入口授权、CSRF、Bearer 转发、静态资源和 SPA 回退 |
| 业务 | manager-service | 共享登录、OAuth2/OIDC 授权服务器、账户 CRUD、权限目录、登录记录、撤销和审计 |
| 公共协议 | common-api | `ApiResponse<T>`、`PageResponse<T>` |
| 公共安全 | common-security-core | 安全配置属性、JWT 校验契约、权限转换、共享 Cookie 常量 |
| MVC 基础设施 | common-resource | JWT decoder、资源服务安全、Servlet 错误处理、追踪和 MVC 异步配置 |
| 网关基础设施 | common-gateway | 响应式 JWT、安全链、CSRF、Token relay、错误处理、追踪、SPA 和可选 OAuth2 客户端适配 |

Manager Service 使用 `app + infra` 分层：Controller 调用应用服务，应用服务编排 Mapper 和基础设施。共享登录由 `app/services/BrowserAuthAppService` 编排，`app/services/impl/BrowserLoginTransaction` 承担登录完成、刷新和退出事务，`infra/security/AccountAuthenticator` 负责事务外密码校验。当前没有独立 Domain/Agent 层。

公共 `TokenIssuer` 位于 `common-security-core`，由 Manager Service 装配并执行 JWT 签发，当前没有独立 issuer 模块。`baosys-common` 提供错误码、追踪标识和受管执行器；Web 异常处理与追踪装配分别位于 common-resource 和 common-gateway。网关不访问业务数据库，前端权限展示也不构成可信授权边界。

## 3. 构建依赖

以下箭头表示直接的项目模块依赖，不表示根 POM 聚合关系：

```mermaid
flowchart TD
    Resource["common-resource"] --> Core["common-security-core"]
    Gateway["common-gateway"] --> Core
    Resource --> Common["common"]
    Gateway --> Common
    Common --> CommonApi["common-api"]
    Api["manager-api"] --> CommonApi["common-api"]
    Service["manager-service"] --> Api
    Service --> CommonApi
    Service --> Core
    Service --> Resource
    Web["manager-web"] --> Gateway
    Web -. "构建并复制 dist" .-> UI["manager-ui"]
```

根 Reactor 聚合五个公共模块、Manager 聚合模块和 Manager Web 网关；Manager 包含 API 和 Service。UI 由 Manager Web 构建插件集成。详细作用域和验证方式见 [Maven 依赖边界](dependency-boundaries.md)。

## 4. HTTP 路径模型与约定路径

### 4.1 业务请求与 SPA 分层模型

| 层次 | 通用模板 | Manager 示例 |
|---|---|---|
| 前端 SPA 入口 | `/baosys-<slug>/` | `/baosys-manager/`（无尾斜杠时 308 补齐并保留查询参数） |
| 浏览器 API 入口 | `/api/baosys-<slug>/v1/...` | `/api/baosys-manager/v1/users` |
| 网关路由匹配 | `/api/baosys-<slug>/**` | `/api/baosys-manager/**` |
| 网关 `StripPrefix=1` 后 | `/baosys-<slug>/v1/...` | `/baosys-manager/v1/users` |
| 服务 `context-path` | `/baosys-<slug>` | `/baosys-manager` |
| 控制器接口前缀 | `/v1/...` | `/v1/users` |

### 4.2 平台约定与保留路径速查

| 分类 | 路径模式 | 承载端 / 路由流向 | 认证、授权与 CSRF 边界 | 公网暴露 |
|---|---|---|---|---|
| **业务 API** | `/api/baosys-<slug>/**` | Nginx 保留路径 → 对应子系统 Gateway（剥离 `/api`）→ Service | 按 `access-rules` 首次匹配校验入口权限（如 `MGR`、`DEMO`）；开启网关 CSRF 时 Cookie 写请求需校验 CSRF（显式 `Authorization: Bearer` 豁免）；未匹配任何规则的 `/api/**` 网关一律拒绝（`denyAll`） | 是（经 Nginx → Gateway） |
| **网关 CSRF** | `/api/baosys-<slug>/csrf` | 对应子系统 Gateway 本地处理（`CsrfController`） | 自动加入公开路径；格式须匹配 `/api/[a-zA-Z0-9-]+/csrf`，各网关须配置全平台唯一的 `csrf-cookie-name` | 是（经 Nginx → Gateway） |
| **共享认证 API** | `/api/baosys-manager/v1/browser-auth/**` | Manager Gateway → Manager Service | 网关 `permit-all-paths` 放行；`BAOSYS_REFRESH_TOKEN` Cookie Path 限定为 `/api/baosys-manager/v1/browser-auth`；开启网关 CSRF 时写请求仍受 CSRF 保护（不因显式 Bearer 豁免） | 是（经 Nginx → Gateway） |
| **全局共享 API** | `/api/baosys-manager/v1/users/me`<br/>`/api/baosys-manager/v1/systems` | Manager Gateway → Manager Service | 须排在 `MGR` 规则之前且省略 `permission`，仅要求有效登录身份，不要求 `MGR` 入口权限 | 是（经 Nginx → Gateway） |
| **前端 SPA 与统一登录/登出** | `/baosys-<slug>/`（Hash 路由）<br/>`/baosys-manager/#/login`<br/>`/baosys-manager/#/sign-out` | Nginx 剥离前缀 → 对应子系统 Gateway 静态托管 | 静态资源公开；所有子系统登录与退出统一跳转 Manager 的 `#/login` 与 `#/sign-out` | 是（经 Nginx → Gateway） |
| **OAuth 2.1 / OIDC 协议端点** | `/baosys-manager/oauth2/**`（`authorize`/`token`/`jwks`/`revoke`/`introspect`）<br/>`/baosys-manager/userinfo`<br/>`/baosys-manager/connect/logout` | Nginx 保留路径直转 Manager Service（不经 Gateway） | 由 Spring Authorization Server 托管，授权码强制 PKCE `S256`；内部服务验签 JWKS 可直连内网 Service | 按需（仅接入外部 OAuth 客户端时经 Nginx 暴露） |
| **OAuth / OIDC 发现端点** | `/baosys-manager/.well-known/openid-configuration`<br/>`/.well-known/oauth-authorization-server/baosys-manager` | Nginx 直转 Manager Service（后者映射至 `/baosys-manager/.well-known/oauth-authorization-server`） | 公开只读元数据；遵循 OIDC Discovery 与 RFC 8414 路径约定 | 按需（同上） |
| **网关 OAuth2 客户端（可选）** | `/oauth2/authorization/*`<br/>`/login/oauth2/code/*`<br/>`/logout` | 业务子系统 Gateway（仅 `baosys.security.gateway.browser-oauth2-enabled=true` 时启用） | 与默认共享 Cookie 模式严格互斥；Manager Web 默认关闭 | 仅启用该模式的外部网关 |
| **Service 框架保留路径** | `/login`、`/logout`、`/error` | Manager Service（基于 `context-path`） | 由 `AuthorizationServerConfiguration` 的 `loginChain` 拦截，不生成默认表单，统一跳转共用 Vue 登录页 | 否 |
| **健康探针与运维端点** | `/actuator/health/**`、`/actuator/info`<br/>`/actuator/metrics`、`/actuator/gateway`（仅网关只读） | 各 Gateway 与 Service 本地 | 基线默认仅放行 `/actuator/health/**` 与 `/actuator/info`（`health.show-details=never`）；其余 `/actuator/**` 一律要求有效认证 | **否（仅内网 / 探针）** |
| **API 文档** | `/swagger-ui/**`、`/v3/api-docs/**` | Manager Service（基于 `context-path`） | Manager Service 覆盖段中放行，仅用于开发与内网调试 | **否（仅内网 / 开发）** |

### 4.3 保留前缀与配置约束

- **SPA 回退排除清单**：`SpaWebAutoConfiguration` 内置排除 `api`、`actuator`、`assets`、`oauth2`、`login/oauth2`、`logout`、`csrf`，不将其回退到 `index.html`；网关基线（`baosys/gateway.yml`）同时配置 `baosys.spa.fallback.excluded-prefixes: [baosys-]`，避免误吞其他子系统路径。
- **公开路径列表整表覆盖**：Spring Boot 对列表属性采用整表替换而非追加，应用覆写 `permit-all-paths` 时必须显式保留 `/actuator/health/**` 与 `/actuator/info`。
- 完整 Nginx 路由模板见 [nginx-path-routing.conf](../nginx-path-routing.conf) 与 [启动与部署](../development.md#按路径部署与子系统接入)；新增子系统的命名与路径约束见 [新子系统接入规范](../subsystem-integration-guide.md#2-接入前必须确定的命名与元参数)。

## 5. 认证与授权链路

内部浏览器通过 Manager 登录页提交用户名和密码，由 `/v1/browser-auth/login` 下发同主机共享的 HttpOnly Access/Refresh Cookie。Cookie 不区分端口；允许返回的来源由系统目录的 `ui-base-url` 和 `home-path` 共同校验。

网关从显式 Authorization 头或 Access Cookie 建立 JWT 身份。显式头优先，即使无效也不回退到 Cookie。随后根据 `baosys.security.gateway.access-rules` 按顺序首次匹配授权：

1. `/api/baosys-manager/v1/users/me` 和 `/api/baosys-manager/v1/systems` 仅要求登录。
2. `/api/baosys-manager/**` 要求 `MGR` authority。
3. 其他未配置的 `/api/**` 拒绝访问。
4. `permit-all-paths` 中的共享登录接口先按公开路径处理；开启网关 CSRF（`CSRF_ENABLED=true`，默认关闭）时写请求仍受网关 CSRF 校验（不因显式 Bearer 豁免），内网 Manager Service 不重复校验请求 Origin。

网关清理可伪造的用户/租户身份头，并从已认证 JWT 向下游写入 Bearer。服务再次验签，使用 `@PreAuthorize` 校验具体接口权限。资源服务没有统一的系统入口权限检查。

业务 Access JWT 以 `permissions` 为唯一权限来源，不签发 `scope`、`system_type` 或 `systemType`。JWT 的 `sub` 是登录记录 ID；当前用户查询再解析为账户 ID。

Manager UI 对非认证接口的 401 尝试一次共享刷新，并合并并发刷新请求；刷新失败或重试仍为 401 时进入登录页，403 不触发刷新。外部 OAuth2/OIDC 授权码流程由 Spring Authorization Server 提供，与内部 Cookie 登录共用授权持久化和账户撤销机制。详见 [认证与会话](../modules/manager/auth_and_session.md)。

## 6. 数据所有权

Manager 默认独占 PostgreSQL 的 `manager` schema，唯一迁移 `V1__init_manager.sql` 创建七张业务/框架表：

- `user_info`、`user_login`、`permission_change_audit`。
- `oauth2_authorization`、`oauth2_authorization_consent`。
- `spring_session`、`spring_session_attributes`。

Flyway 另维护 `flyway_schema_history_manager`。V1 同时创建空闲清理函数和授权撤销触发器。当前仓库没有 V2/V3/V4 升级链，不能将 V1 当成旧数据库升级脚本。表结构及生命周期见 [数据库设计](../modules/manager/database_design.md)。

其他业务服务应通过公开 API 协作，不直接读取 Manager 表；Entity 不跨服务传输。通用响应在 Common API，业务 DTO 在所属 API Jar。

## 7. 配置和部署

| 单元 | 默认端口 | 产物/说明 |
|---|---:|---|
| Manager Service | 9090 | `baosys-manager.jar` |
| Manager Web | 8080 | `baosys-manager-web.jar`，包含 Vue 生产资源 |
| PostgreSQL | 5432 | 默认数据库 `app_db`，schema `manager` |
| Vite 开发服务器 | 5173 | 仅前端开发 |

签名密钥由 `JWT_JWK_SET_LOCATION` 指向外部持久化 JWK 文件，OAuth2 客户端密钥由 `OAUTH2_CLIENT_SECRET_HASH` 提供。`JWT_ISSUER` 在 Manager Service（授权服务器与资源服务器）和 Manager Web 网关中已统一默认为 `http://localhost:9090/baosys-manager`；覆盖部署时须保持两端一致，避免验签 issuer 不一致。

系统与权限目录来自根 [baosys-systems.yml](../../baosys-systems.yml)，构建时复制进 Manager Service，运行时可用 `BAOSYS_SYSTEMS_CONFIG` 指向外部配置。当前默认目录仅包含 MGR。配置变更需要重启加载，没有在线编辑目录 API。

## 8. 横切能力与当前边界

| 能力 | 实现位置 |
|---|---|
| 响应包装与分页 | common-api |
| 业务异常与 Trace ID | Manager `GlobalExceptionHandler`、`ServletTraceFilter` |
| 日志格式 | 可启动模块的 `logback-spring.xml` |
| 健康检查 | Spring Boot Actuator |
| 数据迁移 | Manager Flyway |
| 账户授权审计 | `permission_change_audit`，与账户写操作同事务 |
| 账户撤销 | 应用服务与数据库触发器 |
| 前端构建 | Manager Web Maven 插件 |

当前没有角色、组织、租户、数据权限、Redis、消息队列或分布式追踪平台。Nacos 依赖和配置仅为注释示例；默认通过固定服务 URL 路由。

增加新服务时应同时维护 API/Service 模块、独立数据所有权、网关路由、`access-rules` 及系统权限目录。仅增加目录项不会创建服务或路由。当前权限模型详见 [Manager 权限模型](../modules/manager/permission_model.md)。
