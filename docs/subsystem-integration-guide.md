# BaoSys 新子系统接入规范

本文档定义在 BaoSys 基座上新增独立业务子系统的**完整改动清单、架构约束、配置契约与验收标准**，同时面向开发者阅读与 AI 代理按规执行。

仓库内置可完整运行的最小第二子系统样例 [examples/notes/](../examples/notes/README.md)（系统编码 `DEMO`）；新增业务子系统时，以本文档为规范、以 `examples/notes/` 为代码模板，**禁止从 `baosys-manager` 复制或裁剪业务代码**。

---

## 1. 接入模式选择

BaoSys 支持两类接入形态，接入前先明确归属：

| 模式 | 适用场景 | 浏览器认证方式 | 网关配置 |
| --- | --- | --- | --- |
| **内部业务子系统（默认）** | 同平台、同主机（推荐同源按路径部署）的自研业务系统 | 共享 Manager 登录页与 HttpOnly Cookie（`BAOSYS_ACCESS_TOKEN` / `BAOSYS_REFRESH_TOKEN`） | `baosys.security.gateway.browser-oauth2-enabled=false`（默认） |
| **外部 / OAuth 2.1 子系统** | 独立域名系统，或需要走标准 OAuth 2.1 授权码流程的网关/第三方应用 | 标准 OAuth 2.1 授权码 + 强制 PKCE `S256`（未登录时仍跳转 Manager 共用 Vue 登录页） | 若复用 `baosys-common-gateway`，显式设 `baosys.security.gateway.browser-oauth2-enabled=true` |

> 双模式严格互斥：开启 `baosys.security.gateway.browser-oauth2-enabled=true` 的网关仅接受显式 `Authorization: Bearer` 头与自身 OAuth2 WebSession，不再回退读取共享 `BAOSYS_ACCESS_TOKEN` Cookie；默认内部网关（`false`）行为不变。

下文第 2～9 节详述**内部业务子系统**的完整接入步骤；第 10 节补充**外部 OAuth 2.1 系统**接入要点。

---

## 2. 接入前必须确定的命名与元参数

开始写代码前，先一次性锁定下列参数，全仓前后端、数据库、网关与代理保持一致：

| 占位符 | 示例（Notes 样例） | 硬性约束 |
| --- | --- | --- |
| `<SYS_CODE>` | `DEMO` | 必须匹配 `^[A-Z][A-Z0-9_]*$`，全局唯一，不可与 `MGR` 等已有系统冲突 |
| `<slug>` | `notes` | 小写字母/数字/连字符，用于模块名、路径前缀、schema 名 |
| UI 路径前缀 | `/baosys-notes/` | 必须以 `/` 开头和结尾，且不得与任意已有子系统路径重叠 |
| API 网关前缀 | `/api/baosys-notes` | 与 UI 前缀对应；网关按 `StripPrefix=1` 去掉 `/api` 后转发 |
| Service Context Path | `/baosys-notes` | 必须与网关 `StripPrefix=1` 后的路径一致 |
| PostgreSQL Schema | `notes` | 独立 schema，严禁复用 `manager` schema |
| Flyway 历史表 | `flyway_schema_history_notes` | 独立历史表名，防止多服务共库冲突 |
| 权限编码清单 | `DEMO:note:list`、`DEMO:note:create` | 必须以 `<SYS_CODE>:` 开头，冒号分段非空且匹配 `[A-Za-z0-9._-]+`（支持多段，禁逗号/空白） |
| 本地默认端口 | Service `9091` / Web `8081` / Vite `5174` | 避免与 Manager（`9090` / `8080` / `5173`）、AI（`9092` / `8082` / `5175`）及其他子系统冲突 |

---

## 3. 全仓改动总览

新增一个标准内部业务子系统，改动严格收敛在以下 2 类位置：

### 3.1 新增子系统三目录布局（与 `baosys-manager` 同构）

每个独立业务子系统在仓库根目录与 `baosys-manager`、`baosys-manager-web`、`baosys-manager-ui` 平级组织。推荐使用内置脚手架从 `examples/notes/` 一键生成三目录骨架与 `Dockerfile`（自动替换模块名、包名、端口、Schema 与相对路径，并打印待登记清单）：

```bash
node scripts/init-subsystem.cjs --code CRM --slug crm --name-zh 客户管理 --name-en CRM --service-port 9093 --web-port 8083 --ui-port 5176
# 仅预览将生成的文件清单（不落盘）：追加 --dry-run
```

| 目录 / 模块 | 打包类型 | 职责 |
| --- | --- | --- |
| `baosys-<slug>/`（聚合 `baosys-<slug>-api` + `baosys-<slug>-service`） | pom / jar / Spring Boot jar | 后端聚合目录：`api` 放 HTTP 契约与 DTO，`service` 承载 MVC 资源服务、业务编排、事务与 Flyway |
| `baosys-<slug>-web/`（可选） | Spring Boot jar | WebFlux 业务网关、入口权限校验、共享 CSRF 校验、静态托管前端 `dist`；若生产由 Nginx 直接托管前端静态产物并由外部网关代理 API，可省略 |
| `baosys-<slug>-ui/` | npm SPA（不入 Maven Reactor） | Vue 3 + TypeScript 前端，复用 `@baosys/common-ui` |

### 3.2 修改平台基座文件（仅 4～5 处）

| 基座文件 | 必做改动 |
| --- | --- |
| 根 [pom.xml](../pom.xml) | 在 `<modules>`（或显式 `<profile>`）中登记 `baosys-<slug>` 与（如启用）`baosys-<slug>-web` |
| [baosys-systems.yml](../baosys-systems.yml) | 直接增量注册 `<SYS_CODE>`、`ui-base-url`、`home-path`、中英文 `name` 与全部操作 `permissions` |
| Nginx 路由配置 | 参照 [nginx-path-routing.conf](nginx-path-routing.conf) 增量增加 `/api/baosys-<slug>/`、`= /baosys-<slug>`（308）与 `/baosys-<slug>/` |
| [scripts/check-dependency-isolation.cjs](../scripts/check-dependency-isolation.cjs) | 为新模块的 `api` / `service` / `web` 增加运行时依赖隔离断言 |
| [.github/workflows/ci.yml](../.github/workflows/ci.yml)（如纳入默认主线） | 在 `frontend-and-browser` 增加新 UI 的 `npm ci` + `npm run build` 与 `@baosys/common-ui` 一致性校验 |

---

## 4. 模块一：API 契约（`baosys-<slug>-api`）

1. **Maven 继承与依赖**：
   - `parent` 指向根 `baosys:baosys:1.0.0`。
   - 仅依赖 `baosys:baosys-common-api`；`jakarta.validation:jakarta.validation-api` 与 `org.springframework:spring-web` 声明为 `<optional>true</optional>`。
   - **禁止**引入 `spring-webmvc`、`spring-webflux`、`spring-security-*`、`baosys-common-resource`、`baosys-common-gateway` 或任何 `baosys-manager-*` 模块。
2. **包结构与契约规则**：
   - 统一在基础包下划分：
     - `module/payloads`：请求模型与 Jakarta Validation 注解
     - `module/responses`：响应模型及嵌套结构
     - `module/contract`：HTTP 接口契约（`@RequestMapping`、`@GetMapping` 等）
   - 统一返回 `ApiResponse<T>` 和 `PageResponse<T>`（分页从 0 开始，每页上限 200）。
   - 不混用 `dto` 包，不暴露数据库实体。
   - **非纯 JSON 端点例外**：依赖 Servlet/Spring MVC 类型的端点（如 `SseEmitter` 流式推送、`MultipartFile` 文件上传）可直接声明在 `baosys-<slug>-service` 的 Controller 上，不强制放进 `-api` 模块，以保持 `-api` 不依赖 `spring-webmvc`。

---

## 5. 模块二：资源服务（`baosys-<slug>-service`）

1. **Maven 依赖与打包**：
   - 引入 `baosys-<slug>-api`、`baosys-common`、`baosys-common-api`、`baosys-common-security-core`、`baosys-common-resource` 以及 Spring Boot Web/Security/Resource Server、PostgreSQL 驱动、Flyway、持久层依赖。
   - **严禁依赖** WebFlux/Reactor、`context-propagation`、`baosys-common-gateway` 以及任何 `baosys-manager-*` 模块（含 `baosys-manager-api`、`baosys-manager-service`、`baosys-manager-web`）。
   - 在 `<build>` 中设置全仓唯一的 `<finalName>baosys-<slug></finalName>`，启用 `spring-boot-maven-plugin` 与根 POM 管理的 `maven-antrun-plugin`（将可执行 JAR 收集到 `out/`）。
   - 若单元测试使用 Mockito，启用根 POM 管理的 `maven-dependency-plugin` 并声明：
     ```xml
     <properties>
       <baosys.test.argLine>"-javaagent:${net.bytebuddy:byte-buddy-agent:jar}"</baosys.test.argLine>
     </properties>
     ```
2. **启动类与安全配置**：
   - 启动类必须标注 `@EnableResourceSecurity`（启用资源服务 JWT 验签、权限转换与方法级 `@PreAuthorize`）。
   - Controller 实现 `baosys-<slug>-api` 契约，每个业务接口显式声明 `@PreAuthorize("hasAuthority('<SYS_CODE>:<resource>:<action>')")`。
   - **稳定账户身份**：凡涉及数据归属、创建人、更新人或业务审计，**必须**调用 `JwtAccountId.require(jwt)`（位于 `baosys-common-resource`）获取 `long` 型稳定账户 ID：
     ```java
     long accountId = JwtAccountId.require(jwt);
     ```
     **严禁**将 `jwt.getSubject()`（登录记录 ID）当作账户 ID，**严禁**信任前端参数传入的账户/用户 ID。
3. **异常处理与日志**：
   - 日志由公共基线自动引入 `classpath:baosys/logging/logback-spring.xml`，**无需**在各服务重复创建 `logback-spring.xml`；若需自定义 logger，可优先使用 `logging.level.*`，或自行提供 `logback-spring.xml`（`<include resource="baosys/logging/logback-common.xml"/>`）并在 `---` 覆盖段覆写 `logging.config`。
   - 通用错误（参数校验、401、403、500）与公共 `baosys.common.web.BusinessException`（及其子类）均由 `baosys-common-resource` 自动装配的 `AbstractServletApiExceptionHandler` 统一处理；新建子系统直接抛出 `BusinessException`（或继承子类）即可返回稳定业务码（如 `<PREFIX>_409_001`）与 `TraceIds.current()`，**无需重复编写 `@RestControllerAdvice`**（仅在需要处理 `DuplicateKeyException` 等专属异常时再继承扩展）。
4. **包结构、持久层与容器化约定**：
   - **包结构**：模块规模较小时（如 `examples/notes`）可在 `app/` 下平铺 Controller、Service 与异常处理；业务类增多后（建议超过 6～8 个类），优先参考 `baosys-manager` 按 `app/controllers`、`app/services`、`app/error` 分包保持清晰。
   - **持久层选型**：底座不强绑定单一持久层框架——标准 CRUD 与复杂条件分页可选 MyBatis-Plus（参考 `baosys-manager`），轻量服务或重度 PostgreSQL 方言/JSONB 场景可直接使用 `JdbcTemplate`（参考 `baosys-ai`、`examples/notes`）。
   - **数据库与 Flyway**：使用独立 PostgreSQL schema 与独立 Flyway 历史表（`V1__init_<slug>.sql`），时间列统一使用 `TIMESTAMPTZ`（UTC）；**严禁**查询、关联或外键引用 `manager` schema 下的任何表（如 `user_info`、`user_login`）。
   - **容器化对称性**：纳入默认构建的子系统建议同步提供与 `baosys-manager-service` 同构的 `Dockerfile` 与 `.dockerignore`。
5. **`application.yml` 必需配置模板**（导入 `classpath:baosys/resource.yml` 与 `classpath:baosys/postgres.yml` 会自动加载运维基线、日志基线、JWT 验签基线、默认数据源与 Flyway 公共项；如需追加 `permit-all-paths`，请在文件末尾 `---` 覆盖段中显式写全列表）：
   ```yaml
   server:
     forward-headers-strategy: ${<UPPER_SLUG>_FORWARD_HEADERS_STRATEGY:none}
     port: ${<UPPER_SLUG>_PORT:9091}
     servlet:
       context-path: ${<UPPER_SLUG>_CONTEXT_PATH:/baosys-<slug>}
   spring:
     application:
       name: baosys-<slug>
     config:
       import:
         - classpath:baosys/resource.yml
         - classpath:baosys/postgres.yml
     datasource:
       hikari:
         schema: ${<UPPER_SLUG>_DB_SCHEMA:<slug>}
     flyway:
       default-schema: ${<UPPER_SLUG>_DB_SCHEMA:<slug>}
       schemas: ${<UPPER_SLUG>_DB_SCHEMA:<slug>}
       table: flyway_schema_history_<slug>
   ```

---

## 6. 模块三：网关与静态宿主（`baosys-<slug>-web`）

1. **Maven 依赖与前端打包**：
   - 引入 `baosys-common`、`baosys-common-gateway`、`spring-cloud-starter-gateway-server-webflux`、`spring-boot-starter-security-oauth2-resource-server`、`spring-boot-starter-actuator`（以及可选的 `spring-boot-starter-security-oauth2-client`、`spring-cloud-starter-loadbalancer`、`caffeine`）。
   - **严禁依赖** Servlet API、Spring MVC、Tomcat、`baosys-common-resource` 或任何 `baosys-manager-*` 模块。
   - 在 `<properties>` 声明 `<ui.path>` 指向本子系统 UI 目录、`<baosys.ui.copy.skip>false</baosys.ui.copy.skip>`（启用根 POM 统一管理的 `copy-ui-into-jar` 将 `${ui.path}/dist` 复制到 `static/`）及 `<finalName>baosys-<slug>-web</finalName>`；在 `<build><plugins>` 启用根 POM 管理的 `frontend-maven-plugin`、`spring-boot-maven-plugin` 与 `maven-antrun-plugin`。
2. **启动类、日志与容器化**：
   - 启动类必须标注 `@EnableGatewaySecurity`。
   - 日志由公共基线自动引入 `classpath:baosys/logging/logback-spring.xml`，无需单独创建 `logback-spring.xml`。
   - 网关只负责路由、JWT 认证、入口权限校验、共享 CSRF 校验与 SPA 静态资源托管，**不承载业务 CRUD，不直连数据库**。
   - 纳入默认构建的网关建议同步提供与 `baosys-manager-web` 同构的 `Dockerfile` 与 `.dockerignore`。
3. **`application.yml` 必需配置模板**（导入 `classpath:baosys/gateway.yml` 会自动嵌套加载运维基线、日志基线、JWT 验签基线，并复用代理头、静态资源缓存、SPA 默认设置、共享 CSRF 校验及 `/actuator/health/**`、`/actuator/info` 探针放行）：
   - **方式 A（同仓主线子系统，推荐，参考 `baosys-manager-web`、`baosys-ai-web`）**：在 `baosys-common-gateway` 的 `baosys/gateway.yml` 统一维护全站路由并集与 `access-rules`，各子系统网关的 `application.yml` 仅需约 12 行：
     ```yaml
     server:
       port: ${<UPPER_SLUG>_GATEWAY_PORT:8082}

     spring:
       application:
         name: baosys-<slug>-web
       config:
         import: classpath:baosys/gateway.yml

     baosys:
       spa:
         base-path: /baosys-<slug>
     ```
   - **方式 B（独立/示例子系统，不改公共 `gateway.yml`，参考 `examples/notes/baosys-notes-web`）**：在后续 `---` 文档中覆写本系统 `routes` 与 `access-rules`（生产经外层 Nginx 与 Manager 聚合）：
     ```yaml
     server:
       port: ${<UPPER_SLUG>_GATEWAY_PORT:8081}

     spring:
       application:
         name: baosys-<slug>-web
       config:
         import: classpath:baosys/gateway.yml

     baosys:
       spa:
         base-path: /baosys-<slug>
     ---
     spring:
       cloud:
         gateway:
           server:
             webflux:
               routes:
                 - id: baosys-<slug>
                   uri: ${<UPPER_SLUG>_SERVICE_URL:http://localhost:9091}
                   predicates:
                     - Path=/api/baosys-<slug>/**
                   filters:
                     - StripPrefix=1

     baosys:
       security:
         gateway:
           access-rules:
             - path: /api/baosys-<slug>/**
               permission: <SYS_CODE>
     ```
   > 代理头红线：`baosys/gateway.yml` 默认固化了 `server.forward-headers-strategy: none`、启用 `httpserver.customizer-enabled: true`、关闭 `forwarded` 并开启无前缀无追加的 `x-forwarded`（`prefix-enabled: false` 与 `*-append: false`），请勿在业务网关中破坏这些基线；公网入站代理通过 `GATEWAY_TRUSTED_PROXIES`（精确 Java 正则，默认空、严禁 `.*`）配置。

---

## 7. 模块四：前端 SPA（`baosys-<slug>-ui`）

前端细节需同时遵守 [前端公共开发规范](frontend-conventions.md)，以下为子系统接入强制项：

1. **工具链与公共包依赖**：
   - `package.json` 声明 `"engines": { "node": ">=22.4.0" }`，依赖 `"@baosys/common-ui": "file:../baosys-common-ui"`（按实际目录层级写相对路径），依赖版本与 [baosys-manager-ui/package.json](../baosys-manager-ui/package.json) 对齐。
   - 必须提供 `.npmrc` 且包含 `install-links=true`，确保 `npm ci` 将本地包打包安装到 `node_modules`；修改 `baosys-common-ui` 源码后必须在所有消费 UI 目录重新执行 `npm ci`（或 `npm install`）刷新副本。
2. **Vite 与路由**：
   - `vite.config.mts` 设置 `base: '/baosys-<slug>/'`；开发代理同时代理本系统 `/api/baosys-<slug>`（至本网关）与 `/api/baosys-manager`（至 Manager 网关，供 `/users/me`、`/systems`、`/browser-auth/refresh` 使用）。
   - 使用 Vue Router **Hash 模式**（`createWebHashHistory('/baosys-<slug>/')`）。
3. **请求层与共享 CSRF**：
   - 必须使用 `@baosys/common-ui/request` 的 `createRequests`。全平台默认共享 Manager 签发的统一 CSRF 端点（`/api/baosys-manager/v1/browser-auth/csrf`）与共享 Cookie，子系统无需再配置独立 CSRF 路径：
     ```ts
     const authPrefix = '/api/baosys-manager/v1/browser-auth'

     const requests = createRequests({
       authPrefix,
       async recoverSession(sent, assertActive) {
         try {
           await refreshLogin(
             sent,
             async () => {
               assertActive()
               try {
                 await requests.perform<void>(
                   { method: 'POST', url: authPrefix + '/refresh', data: {} },
                   true
                 )
               } catch (failure) {
                 assertActive()
                 throw failure
               }
               assertActive()
             },
             (failure) => failure instanceof AxiosError && failure.response?.status === 401
           )
         } catch (failure) {
           assertActive()
           if (failure instanceof LoginExpiredError) emitter.emit('go-login')
           throw failure
         }
       }
     })
     ```
   - 保留 `RequestError` 的 `code`、`status`、`traceId`，页面按业务码分支处理并按需展示 `traceId`。
4. **身份恢复、权限判断与导航**：
   - 不在子系统内实现登录表单、密码提交或登出接口调用，不把 Token 写入 `localStorage` / `sessionStorage` / URL。
   - 通过 Manager 接口 `GET /api/baosys-manager/v1/users/me` 和 `GET /api/baosys-manager/v1/systems` 原子加载并发布用户与目录快照；身份复核期间调用 `invalidateRequests()` 使旧请求失效。
   - **未登录 / 401 失效**：跳转到 Manager 登录页，并将完整当前地址编码进 Hash 查询参数：
     `<VITE_MANAGER_UI_BASE_URL>#/login?redirect_url=<encodeURIComponent(window.location.href)>`（使用 `URLSearchParams` 编码，放 `#/login?` 之后而非 `#` 之前）。
   - **已登录但缺少 `<SYS_CODE>` 入口权限**：跳转至 Manager 的 `/baosys-manager/#/authorized-systems`（或渲染公共 `AuthorizedSystemsView`），**禁止**反复跳登录页造成死循环。
   - **缺少具体操作权限（如 `<SYS_CODE>:item:create`）**：界面隐藏/禁用按钮，同时后端返回 403 时正常提示错误，不触发刷新或跳转登录。
   - **Manager 基址配置**：非 Manager 子系统在生产构建时须配置 `VITE_MANAGER_UI_BASE_URL`（以 `/` 结尾，与当前页面同主机同协议，不含凭据/查询/Hash）；同源按路径部署时可回退为 `/baosys-manager/`。

---

## 8. 统一登出与会话边界

所有子系统（含 Manager 自身）必须遵守以下统一登出规范，禁止私自变通：

1. **入口与导航**：
   - 用户点击“退出登录”时，发起页面**只能导航到**配置的 Manager 完整基址下的 `/baosys-manager/#/sign-out`（可按需附带 `redirect_url` 供重新登录后返回，退出页只透传给登录页、不直接跳转）。
   - **禁止**子系统直接发送 `POST /api/baosys-manager/v1/browser-auth/logout`。
   - **禁止**只跳转 `/baosys-manager/#/login` 代替登出。
2. **Manager 退出页执行契约**：
   - `/baosys-manager/#/sign-out` 为公开路由，挂载后自动获取同源认证锁与 `GET /api/baosys-manager/v1/browser-auth/csrf`，随后至多发送一次 `POST /api/baosys-manager/v1/browser-auth/logout`（`{}`），不需要用户二次确认。
   - 服务端撤销当前 Refresh Cookie 对应的内部授权，并通过 `Set-Cookie` 将 `BAOSYS_ACCESS_TOKEN`（`Path=/`）与 `BAOSYS_REFRESH_TOKEN`（`Path=/api/baosys-manager/v1/browser-auth`）的 `Max-Age` 置为 `0`；JavaScript 不读取或手删 HttpOnly Cookie。
   - 仅在登出接口成功后更新认证版本、广播同源标签页、清理前端快照并路由替换到 `/baosys-manager/#/login`；CSRF 获取失败或登出请求失败时停留退出页展示错误并提供手动重试，不自动循环重试，也不触发刷新。
3. **安全与部署边界**：
   - 内部登出仅撤销当前浏览器的共享登录授权，不退出其他设备，也不撤销外部 OAuth 授权；已被复制且仅做离线 JWT 验签的 Access Token 仍可能有效至过期。
   - **推荐同源按路径部署**：同一 Origin 下多标签页共享 `localStorage` 与 Web Locks，实现并发 401 刷新单飞、切号即时通知、共享 CSRF 校验与登出同步。
   - **本地多端口开发（有限支持）**：同一主机不同端口共享 Host-only Cookie，但**不共享** `localStorage`、`BroadcastChannel` 或 Web Locks；不承诺跨端口刷新锁，也不新增跨端口协调桥。

---

## 9. 平台基座改动细则

### 9.1 登记系统与权限目录（`baosys-systems.yml`）

在 [baosys-systems.yml](../baosys-systems.yml)（或外部 `BAOSYS_SYSTEMS_CONFIG` 文件）的 `baosys.systems` 下直接增量新增条目：

```yaml
    - system-type: <SYS_CODE>
      ui-base-url: "${<UPPER_SLUG>_UI_BASE_URL:${BASE_URL:http://localhost:8081}/baosys-<slug>/}"
      home-path: /
      name: { zh-CN: 业务中文名, en-US: Business English Name }
      permissions:
        - code: <SYS_CODE>:<resource>:list
          name: { zh-CN: 查看列表, en-US: View list }
        - code: <SYS_CODE>:<resource>:create
          name: { zh-CN: 新建记录, en-US: Create record }
```

启动期 `SystemCatalog` 会强制校验以下规则，违背任一条都将阻止 Manager Service 启动：

- `system-type` 匹配 `[A-Z][A-Z0-9_]*` 且全局唯一；
- 所有 `permissions[].code` 以 `<system-type>:` 开头、冒号分段非空且匹配 `[A-Za-z0-9._-]+` 且全局唯一；
- `ui-base-url` 必须以 `/` 结尾、与 `MANAGER_PUBLIC_ORIGIN` 同主机同协议，且任意两个系统的 `ui-base-url` 范围不可重叠；
- `home-path` 必须以 `/` 开头且落在所属系统的 `ui-base-url` 范围内。
- 修改目录后必须重启 Manager Service；新增权限不会自动授予已有账号，需在 Manager 界面显式分配。

### 9.2 Nginx 反向代理路由

在公网 TLS `server` 块中，沿用统一的代理头清洗配置（见 [nginx-path-routing.conf](nginx-path-routing.conf)），为新子系统追加以下三条 `location`：

```nginx
location ^~ /api/baosys-<slug>/ {
    proxy_pass http://127.0.0.1:8081;
}
location = /baosys-<slug> {
    return 308 /baosys-<slug>/$is_args$args;
}
location ^~ /baosys-<slug>/ {
    proxy_pass http://127.0.0.1:8081/;
}
```

### 9.3 依赖边界检查与启动

1. 在 [scripts/check-dependency-isolation.cjs](../scripts/check-dependency-isolation.cjs) 中追加新子系统的 `api`、`service`、`web` 三个检查条目（禁止依赖任何 `baosys-manager-*` 模块，严格隔离 MVC 与 WebFlux）。
2. 本地一键启动可通过参数指定本次启动组，例如：
   ```powershell
   .\startup.bat baosys-manager.jar baosys-manager-web.jar baosys-<slug>.jar baosys-<slug>-web.jar
   ```

---

## 10. 外部 / OAuth 2.1 子系统接入要点

若接入方是独立域名的第三方应用，或某业务网关需要启用 OAuth 2.1 授权码模式：

1. **在 Manager Service 注册独立客户端**：通过 `SPRING_CONFIG_ADDITIONAL_LOCATION=file:./clients.yml` 注册独立 `client-id` 与 `{bcrypt}` 编码密钥，**严禁复用 `baosys-web`**；必须设置 `require-proof-key: true`（Manager 授权端点全局强制 `code_challenge_method=S256`，拒绝无 PKCE 或 `plain`）。配置示例见 [启动与部署 - 独立 OAuth 客户端](development.md#独立-oauth-客户端)。
2. **若业务网关复用 `baosys-common-gateway`**：显式配置 `baosys.security.gateway.browser-oauth2-enabled=true` 并提供 `spring.security.oauth2.client` 注册；`BrowserOAuth2Configuration` 会自动附加 PKCE `S256` 并关闭共享 `BAOSYS_ACCESS_TOKEN` Cookie 回退，避免与内部共享 Cookie 互相干扰。
3. **发现与协议端点**：客户端从公开 OIDC Discovery（`<JWT_ISSUER>/.well-known/openid-configuration`）或 OAuth Metadata 读取端点；未登录用户自动跳转 Manager 共用 Vue 登录页，登录后回跳授权端点并签发授权码。

---

## 11. AI 执行红线与强制验收清单

> 当指示 AI 按本文档新增业务子系统时，AI **必须**先核对以下红线与全部验收项，不得跳过任何一项。

### 11.1 禁止事项（硬红线）

1. **禁止跨模块依赖 Manager**：新子系统的 `api` / `service` / `web` 均不得引入 `baosys-manager-api`、`baosys-manager-service`、`baosys-manager-web`。
2. **禁止直连 Manager 数据库表**：严禁读取或外键关联 `manager` schema 下的任何表。
3. **禁止混用 Servlet 与 WebFlux**：`service` 不得出现 WebFlux/Reactor/`context-propagation`；`web` 不得出现 Servlet/MVC/Tomcat。
4. **禁止将 JWT `sub` 当账户 ID**：归属与审计必须使用 `JwtAccountId.require(jwt)`。
5. **禁止复制登录/登出实现**：前端必须跳 Manager `#/login` 与 `#/sign-out`，不得在子系统内发送 `/browser-auth/login` 或 `/browser-auth/logout`。
6. **禁止绕过公共 CSRF 契约**：所有写请求必须通过 `@baosys/common-ui/request` 的 `createRequests` 沿用全站统一共享 CSRF 机制，不得在网关或前端私自关闭或篡改公共校验逻辑。
7. **禁止改动网关代理头策略**：网关保持 `server.forward-headers-strategy: none` 且 `GATEWAY_TRUSTED_PROXIES` 不得使用 `.*`。
8. **禁止把 Token 写入前端存储或 URL**：Access/Refresh Token 仅保留在 HttpOnly Cookie。
9. **禁止仅做前端按钮隐藏**：所有业务接口必须在后端 Controller 用 `@PreAuthorize` 校验权限。
10. **禁止写入本机绝对路径或顺手升级公共依赖版本**：Mockito agent 使用根 POM 可移植配置；Java/Spring/Node/Vue 版本一律沿用基座锁定版本。

### 11.2 必过验收清单

| 类别 | 验收项与命令 |
| --- | --- |
| 编译与单测/集成测试 | `mvn -B verify -Pintegration-tests "-Dskip.frontend=true"` 通过（包含新服务的依赖隔离单测与 Testcontainers PostgreSQL 集成测试，覆盖权限拒绝 403、`JwtAccountId.require(jwt)` 归属隔离、业务错误码 + `traceId`） |
| 依赖边界检查 | `node scripts/check-dependency-isolation.cjs`（含新模块断言）全量 `PASS` |
| 前端类型与生产构建 | 新 UI 目录 `npm ci` 与 `npm run build`（`vue-tsc --noEmit && vite build`）通过，确认 `node_modules/@baosys/common-ui` 与源码一致 |
| 端到端业务闭环 | 在同源 Nginx 拓扑（双网关 `CSRF_ENABLED=true`）验证：未登录访问 → Manager 登录 → 回跳原页；仅拥有 `<SYS_CODE>` 无 `MGR` 权限可正常使用；缺少操作权限时界面与 403 一致；共享 CSRF 校验正常；并发 401 单飞刷新；统一跳 `/baosys-manager/#/sign-out` 退出后双侧接口均返回 401（可参照 [scripts/tests/dual-system.test.cjs](../scripts/tests/dual-system.test.cjs) 扩展或新增回归脚本） |
| 代码整洁检查 | `git diff --check` 无空白异常；文档相对链接与命令有效 |
