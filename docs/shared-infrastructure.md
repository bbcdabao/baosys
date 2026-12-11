# 公共基础设施

[English](shared-infrastructure.en.md)

基础实现、密码编码、日志和运维资源放在 `baosys-common`；WebFlux、SPA 和网关安全放在 `baosys-common-gateway`；MVC 和资源服务安全放在 `baosys-common-resource`。HTTP 协议模型仍在 `baosys-common-api`，`baosys-common-security-core` 保持独立。
前端实现放在 `baosys-common-ui`（npm 包 `@baosys/common-ui`），由 Manager UI 及最小第二子系统样例 `examples/notes/baosys-notes-ui` 通过本地依赖消费。

## SPA 托管

Manager Web使用公共 `SpaWebAutoConfiguration`，配置如下：

```yaml
baosys:
  spa:
    enabled: true
    base-path: /baosys-manager
    resource-location: classpath:/static/
    fallback:
      enabled: true
      excluded-prefixes:
        - baosys-
```

组件默认不启用；前缀必须是非根绝对路径，不带尾斜杠。
资源位置支持 `classpath:/` 和 `file:/`，目录末尾自动补 `/`，入口是该目录的 `index.html`。
同时支持带前缀访问和反向代理剥离前缀后的根路径访问。无尾斜杠的入口以 308 跳转并保留原始查询参数。
`baosys.spa.fallback.enabled` 默认 `false`（纯 Hash 模式，不回退未命中路径）；开启后，GET/HEAD 且接受 HTML 且无文件扩展名的客户端路由会回退到入口，内置排除 `api`、`actuator`、`assets`、`oauth2`、`login/oauth2`、`logout`、`csrf`，并可通过 `fallback.excluded-paths`（按路径段追加）与 `fallback.excluded-prefixes`（按前缀追加）扩展排除规则。
修改托管前缀时，仍需同步 Vite base、Router base、反向代理和登录回跳地址。

## 日志

`baosys/operations.yml` 默认通过 `logging.config=classpath:baosys/logging/logback-spring.xml` 引入公共日志入口（内部包含 `baosys/logging/logback-common.xml`），各应用无需再复制 `logback-spring.xml`。
默认 INFO、控制台和 UTF-8 文件、MDC traceId、文件滚动策略保持不变。
仍使用 `logging.file.*`、`logging.level.*` 和 `logging.logback.rollingpolicy.*` 覆盖。
如需应用专属 Logback 配置，可在自身保留 `logback-spring.xml`（包含 `baosys/logging/logback-common.xml` 并在其后追加 logger），并在后续 `---` 文档覆盖 `logging.config`。

## 稳定账户身份

Access JWT 的 `sub` 保留登录记录 ID；`account_id` 表示稳定账户 ID。共享登录、OAuth 授权码与刷新均从 Manager 事务内读取的账户签发该声明，重登或换设备不会改变同一账户的标识。声明是 `1` 至 `9223372036854775807` 的十进制字符串，禁止正负号、前导零、空白及数字类型；JavaScript 消费方保留字符串，不使用 `Number()` 转换。现有 HTTP DTO 的 ID 类型不随之改变。

需要业务归属、创建人或审计身份时，显式调用 common-resource 的 [`JwtAccountId.require(jwt)`](../baosys-common-resource/src/main/java/baosys/common/resource/security/JwtAccountId.java)，返回可写入 BIGINT 的 `long`。参数必须来自资源服务器已经验签、校验标准声明的 `Jwt`；该方法不执行验签、会话查询或业务授权，也不接受客户端请求中的账户 ID。

```java
@PostMapping
public ApiResponse<Void> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateRecord request) {
    long ownerId = JwtAccountId.require(jwt);
    jdbc.update("INSERT INTO identity_example_record(owner_id, body) VALUES (?, ?)", ownerId, request.body());
    return ApiResponse.success(TraceIds.current());
}
```

完整的[可执行归属示例](../baosys-manager/baosys-manager-service/src/test/java/baosys/example/AccountOwnedRecordController.java)只操作自己的表，列表查询也以该账户 ID 过滤，不访问 Manager 账户或会话表。[身份集成测试](../baosys-manager/baosys-manager-service/src/test/java/baosys/manager/app/controllers/AccountIdentityIntegrationTest.java)使用真实 PostgreSQL 和签名令牌验证写入、重登后读取、换号隔离及旧令牌刷新。该测试示例不进入生产 JAR；完整的最小第二子系统实现见 [examples/notes/](../examples/notes/README.md)（通过 `-Pexamples` 可选构建）。实际业务仍按需配置操作权限。

缺失或非法 `account_id` 抛出 `InvalidBearerTokenException`，经公共错误处理返回 HTTP 401、`UNAUTHORIZED` 和 `WWW-Authenticate: Bearer ... error="invalid_token"`，challenge 描述要求刷新或重登。绝不把 `sub` 当作账户 ID。`JwtTokenValidators` 不全局强制新增声明，因此 Manager 现有接口继续兼容旧令牌；其 `/users/me`、审计操作和会话管理仍按登录记录解析账户并检查撤销。只依赖离线 JWT 的业务不会因此获得即时撤销能力。

升级时先更新签发端，再启用依赖账户声明的业务。已有共享登录或 OAuth 刷新令牌可换取包含 `account_id` 的新 Access JWT；刷新失效时重新登录。自定义签发调用需要为 `TokenIssuer.AccessTokenSubject` 显式传入已验证的账户 ID，没有从 `sub` 推导的兼容构造器。MVC 资源服务统一通过 `common-resource` 的 `JwtAccountId` 读取该声明；OIDC ID Token 的账户 `sub` 语义不变。

## 前端请求与认证

`@baosys/common-ui/authCoordinator` 统一账号版本、页内队列、Web Locks、跨标签页通知和刷新合并。
`@baosys/common-ui/request` 的 `createRequests` 统一 CSRF 获取、账号版本检查、最多一次 401 恢复重试、
响应拆包与 `RequestError` 转换。业务响应类型统一为 `ApiResponse<T>`，原 `ApiResult` 已移除。

`RequestError` 保留 `message`、HTTP `status` 和可选的服务端 `code`、`traceId`，HTTP 200 的业务失败同样保留真实状态。非 JSON、空响应或非法字段使用受类型检查的失败结果；超时和网络失败不虚构 HTTP 状态或业务码。旧的两参数构造方式兼容，元数据可通过第三个 `{ code, traceId }` 参数提供。页面按错误码处理业务分支，按需展示 traceId，请求层不弹窗或自动上报。

认证内部通道保留 Axios HTTP 错误以判断刷新结果，业务边界再统一转换；`AccountChangedError`、`LoginExpiredError` 和已转换的 `RequestError` 保持原实例，避免丢失语义或重复包装。

每个应用传入自己的 `csrfPath`（可选传入 `authCsrfPath`，默认回退到 `csrfPath`）和 `recoverSession` 回调：Manager 的业务与认证刷新共用同一网关；其他子系统将 `csrfPath` 指向自身网关、将 `authCsrfPath` 指向 Manager 网关（`/api/baosys-manager/csrf`）以保护 `/browser-auth/refresh`。
Manager 通过 `authPrefix` 排除认证端点的自动重试；
登录、注销使用独立认证请求通道，仍受 CSRF 和认证操作协调保护。凭据不写入浏览器存储。

`createRequests` 返回 `invalidate()`，在身份复核或清理会话时使既有普通请求失效，覆盖等待 CSRF、迟到响应及 401 恢复重试。`recoverSession(sent, assertActive)` 在刷新发送前、返回后调用 `assertActive()`，再发布刷新结果或登录失效，避免旧恢复影响新身份；这不会撤销已经发送到服务端的操作。

Manager Store 用 `checking`、`ready`、`error`、`expired` 等明确状态协调身份，将用户与目录作为单个内存快照发布。复核失败保留旧快照仅供展示，受保护布局复用 `PageState` 提供重试；只有身份与路由权限确认后才挂载业务页。两个管理列表通过小型 `useLatestRequest` 处理乱序与离页，具体接入规则见[前端规范](frontend-conventions.md#认证-store-与角色边界)。

公共包使用 TypeScript 源码导出，没有单独发布步骤。各消费 UI 的 `.npmrc` 固定 `install-links=true`，
将本地包打包安装到各自 `node_modules`，Axios 由应用提供。修改公共包后在各消费 UI 目录（`baosys-manager-ui`、`examples/notes/baosys-notes-ui`）重新执行 `npm ci`，
避免继续使用旧安装副本。修改依赖清单时更新对应 `package-lock.json`，不要手改锁文件。
Vite 显式预构建公共入口及 Arco 自动导入的样式入口，避免首次访问懒加载页面时重新优化依赖、整页重载并丢失认证状态。浏览器测试在每个应用内部串行运行，冷缓存也应一次通过，不能依靠重跑掩盖首次加载问题。

## 构建

根 `pom.xml` 集中管理 Node `v22.4.0`、npm `10.8.1`、`frontend-maven-plugin 1.15.1` 和插件执行配置，与前端 `engines.node`（`>=22.4.0`）及 CI 保持一致。
Manager Web（以及 `-Pexamples` 下的 `examples/notes/baosys-notes-web`）只指定 `ui.path` 并启用插件；均执行 `npm ci --no-audit --no-fund` 和 `npm run build`。
UI 与公共 npm 包不加入 Maven Reactor，构建时需要保留仓库内的相对目录布局。
`-Dskip.frontend=true` 可跳过前端安装和构建，发布构建不要使用此开关。
使用 Mockito 的后端模块通过根 POM 管理的 `maven-dependency-plugin:properties` 可移植绑定 `byte-buddy-agent`（不写入本机绝对缓存路径）。

根 POM 通过 `pluginManagement` 提供应用产物收集。可运行应用在 `build/plugins` 中显式启用以下插件，继续保留自身的 Spring Boot 打包插件；公共库不启用：

```xml
<plugin>
  <artifactId>maven-antrun-plugin</artifactId>
</plugin>
```

`verify` 将 `${project.build.finalName}.jar` 复制到根 `out/`；`clean` 只删除该同名文件，不扫描或删除其他内容。各应用的 `finalName` 必须唯一。新增应用无需修改根 POM 的应用白名单，根聚合列表仍按 Maven 模块关系登记；本地启动时显式选择应用组，见 [启动与部署](development.md)。运行目录为 `.run/`，构建生命周期不清理其中的密钥或日志。

## 运维

平台配置基线按职责分四层，通过嵌套 `spring.config.import` 一键复用：
- `baosys-common`：`classpath:baosys/operations.yml`（优雅停机、默认日志入口 `logging.config`、健康/指标基线）
- `baosys-common-security-core`：`classpath:baosys/jwt.yml`（全平台唯一的 JWT 验签基线）
- `baosys-common-gateway`：`classpath:baosys/gateway.yml`（自动导入 `operations.yml` + `jwt.yml`，附加代理头、缓存、SPA 默认项、CSRF 开关及探针白名单）
- `baosys-common-resource`：`classpath:baosys/resource.yml`（自动导入 `operations.yml` + `jwt.yml`，附加资源服务探针白名单）

因此网关应用只需导入 `classpath:baosys/gateway.yml`，资源服务只需导入 `classpath:baosys/resource.yml`。
导入配置优先于同一 YAML 文档中的本地值；应用专属覆盖放在后续 `---` 文档、profile 或环境变量中。
Manager Web 的额外 `permit-all-paths`（含共享登录接口）和 gateway 端点、Manager Service 的额外 `permit-all-paths`（含 Swagger）均采用后续文档覆盖；`csrf-path`、`csrf-cookie-name`、`access-rules`、`routes`、`spa.base-path` 等由各网关自行声明。

- Web 服务正常关闭使用 graceful shutdown；`SHUTDOWN_TIMEOUT` 默认 `20s`，控制 Spring 每个停机阶段的等待。
- 暴露 `health,info,metrics`，健康详情默认隐藏，启用 liveness/readiness，指标带 application 标签。
- Web 网关探针路径为 `/actuator/health/liveness` 和 `/actuator/health/readiness`。
  Servlet 服务路径前面加自己的 context-path，例如 `/baosys-manager/actuator/health/readiness`。
- 健康检查和 info 允许匿名访问；其余 `/actuator/**` 不校验系统管理权限，未公开端点仍要求登录，网关支持显式 Bearer 认证。
  Manager Web 额外保留只读 gateway 端点。不要把 metrics 加入 permit-all-paths。
- 探针默认反映 Spring 应用可用性，不代表所有外部依赖和业务任务均正常。

线程池自己的 `shutdown-timeout-seconds` 与 Spring 停机阶段等待是不同配置，前者仍可能先等待、
中断后再等待一次。强制杀进程不能保证执行关闭回调。

## 验证

根目录运行 `mvn verify -Pintegration-tests`：包含前端安装/构建、默认后端测试、Manager 网关及 PostgreSQL 集成测试；运行 `node scripts/check-dependency-isolation.cjs --examples` 检查运行时依赖边界。
数据库集成测试需要 Docker，本机 HTTP 测试需要回环端口。Manager UI 目录运行 `npm run test:browser`（模拟 API 浏览器套件），本地默认 Edge、CI 默认 Chromium，均可用 `PLAYWRIGHT_CHANNEL` 切换；真实打包后的 Nginx TLS 单系统与双系统端到端验证见 [启动与部署](development.md#可重复的真实链路验证)。
后端测试覆盖公共 SPA 配置、自定义资源目录、路由排除、日志/运维配置导入和管理端点权限。
