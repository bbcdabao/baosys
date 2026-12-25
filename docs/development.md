# 启动与部署

前端开发参见 [前端公共开发规范](frontend-conventions.md)，全平台本地与部署端口清单集中维护在 **[端口总览](ports.md)**。

**简体中文** | [English](development.en.md)

当前系统尚未部署，按空库首次初始化。以下命令默认从仓库根目录执行；环境变量示例使用 PowerShell，每个服务在自己的终端设置。

## 环境与构建

需要 JDK 25、Maven 3.9+、Node.js 22.4+（仓库锁定 `v22.4.0` / npm `10.8.1`，以匹配锁定的 `vue-i18n` 与根 POM）和 PostgreSQL 17。数据库集成测试与端到端代理测试需要 Docker。

```powershell
docker run --name baosys-postgres -e POSTGRES_DB=app_db -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres123456 -p 5432:5432 -d postgres:17-alpine
mvn install -DskipTests "-Dskip.frontend=true"
npm --prefix baosys-manager-ui ci
```

已有 PostgreSQL 时直接创建 `app_db` 并配置连接参数，无需启动容器。Windows 若阻止 `npm.ps1`，用 `npm.cmd` 替代。

## 一键启动打包产物

执行 `mvn verify`（或 `mvn install`）后，Linux 使用 `bash startup.sh`（Bash 4.3+），Windows 使用 `.\startup.bat`。脚本按自身位置定位 `out`，默认自动扫描并启动 `out/` 下的全部可执行 JAR（按 `baosys-manager.jar` → 其余后台服务 → `baosys-manager-web.jar` → 其余 `-web.jar` 顺序，排除 `*-sources.jar` / `*-javadoc.jar`），通过绝对 JAR 路径在 `.run/` 中运行；当启动列表包含 `baosys-ai.jar` 时，脚本还会自动联动拉起 `baosys-ai-runtime`（本地默认端口与全部服务端口详见 **[端口总览](ports.md)**）。按 Ctrl+C 或任一应用退出时，停止本次启动的其余进程（含本次拉起的本地容器），并返回退出码。

可在脚本后列出 `out` 下的 JAR 文件名以仅启动指定子集，例如 `bash startup.sh baosys-manager.jar "custom app.jar"` 或 `.\startup.bat baosys-manager.jar "custom app.jar"`。文件名支持空格，不接受目录路径；全部文件检查通过后才创建运行文件。

未设置 `JWT_JWK_SET_LOCATION` 时，脚本使用 `.run/signing-jwks.json`。若存在旧 `out/signing-jwks.json`，先复制并逐字节校验，保留旧文件；两处内容不同则停止并提示明确选择密钥，不自动覆盖。只有两处都不存在时，才用 PATH 中 JDK 25+ 的 `java` 运行 `scripts/GenerateSigningKey.java` 生成，后续启动复用；空文件报错，不重新生成。

显式设置 `JWT_JWK_SET_LOCATION` 时原样传入，跳过本地密钥迁移与生成。`DEFAULT_ADMIN_ENABLED`、`DEFAULT_ADMIN_USERNAME`、`DEFAULT_ADMIN_PASSWORD` 未设置或为空时才分别使用本地默认值 `true`、`admin`、`LocalAdmin123!`；数据库与日志配置沿用当前环境。相对文件路径以 `.run/` 为基准，外部配置建议使用绝对路径或完整文件 URI。

`out/` 收集可再生成的应用 JAR，`.run/` 保存本地运行密钥和日志。普通构建不清空 `out`；`mvn clean` 只清理模块 `target` 和该应用在 `out` 中的同名 JAR，不删除旧密钥、旧日志或 `.run`。旧日志保留原位，新日志默认写入 `.run`。该一键脚本用于本地开发，独立密钥及手动启动方式见下文。

## 首次准备签名密钥

Manager 必须加载持久化的私有 JWKSet：RSA 至少 2048 位，每个 key 有唯一 `kid`、`use=sig`、`alg=RS256`，其中恰好一个包含私钥。下面用 Node.js 在用户目录生成本地开发密钥；只执行一次，重启复用同一文件。

```powershell
node --input-type=module -e "import {generateKeyPairSync,randomUUID} from 'node:crypto'; import {mkdirSync,writeFileSync} from 'node:fs'; import {homedir} from 'node:os'; import {join} from 'node:path'; const dir=join(homedir(),'.baosys'); mkdirSync(dir,{recursive:true}); const {privateKey}=generateKeyPairSync('rsa',{modulusLength:2048}); const jwk={...privateKey.export({format:'jwk'}),kid:randomUUID(),use:'sig',alg:'RS256'}; writeFileSync(join(dir,'signing-jwks.json'),JSON.stringify({keys:[jwk]}),{flag:'wx',mode:0o600});"
```

该文件包含私钥，不提交仓库。正式部署使用受限访问的独立密钥文件。

## 启动三个进程

Manager Service 终端：

```powershell
$env:JWT_JWK_SET_LOCATION = ([System.Uri](Join-Path $HOME '.baosys/signing-jwks.json')).AbsoluteUri
$env:MANAGER_PUBLIC_ORIGIN = "http://localhost:5173"
$env:MANAGER_UI_URL_SUFFIX = "5173/baosys-manager/"
$env:DEFAULT_ADMIN_ENABLED = "true"
$env:DEFAULT_ADMIN_USERNAME = "admin"
$env:DEFAULT_ADMIN_PASSWORD = "LocalAdmin123!"
mvn -f baosys-manager/baosys-manager-service/pom.xml spring-boot:run
```

客户端密钥默认使用 `{noop}local-dev-client-secret`，本地开发无需设置 `OAUTH2_CLIENT_SECRET_HASH`。该默认值和示例密码仅用于本地开发。正式部署通过 `OAUTH2_CLIENT_SECRET_HASH` 将客户端密钥覆盖为带 `{bcrypt}` 前缀的编码值，并使用独立管理员密码。当前页面登录仍复用 `baosys-web` 注册配置；网关不需要客户端密钥。

管理员默认不自动创建；启用时密码至少 12 位，仅在用户名不存在时创建，不覆盖已有密码或权限。首次创建完成后关闭初始化开关。Flyway 自动执行 V1，无需手动逐个执行 SQL。默认管理员的默认登录子系统为 MGR。

V1 初始化脚本要求 `user_info.default_system_type` 非空且禁止空白、无数据库默认值，账户写入必须显式选择目录中的系统。正式部署库后续如需变更表结构，必须通过递增 Flyway 迁移（V2 及以后）执行，不得修改已执行的 V1 校验和。

Manager Web 终端：

```powershell
mvn -f baosys-manager-web/pom.xml spring-boot:run "-Dskip.frontend=true"
```

前端终端：

```powershell
npm --prefix baosys-manager-ui run dev
```

浏览器访问 `http://localhost:5173/baosys-manager/`。Vite 将 `/api`（含 CSRF）代理到 8080。Service 健康检查为 `http://localhost:9090/baosys-manager/actuator/health`，网关为 `http://localhost:8080/actuator/health`。

## 配置速查

所有环境变量的集中说明见 [环境变量配置说明](environment-variables.md)。下表保留最常用项及部署入口速查。

实际配置见 [Service application.yml](../baosys-manager/baosys-manager-service/src/main/resources/application.yml) 和 [Web application.yml](../baosys-manager-web/src/main/resources/application.yml)。

| 变量 | 进程 | 默认值或要求 |
|---|---|---|
| `DB_URL` | Service | `jdbc:postgresql://localhost:5432/app_db` |
| `DB_USERNAME / DB_PASSWORD` | Service | `postgres / postgres123456`，本地默认值 |
| `MANAGER_DB_SCHEMA` | Service | `manager`，用户需有建 schema 权限 |
| `MANAGER_PORT / MANAGER_CONTEXT_PATH` | Service | `9090 / /baosys-manager` |
| `MANAGER_FORWARD_HEADERS_STRATEGY` | Service | 默认 `none`；可信 Nginx HTTPS 入口下设为 `framework` |
| `JWT_JWK_SET_LOCATION` | Service | 必填，私有 JWKSet 文件资源 URI |
| `OAUTH2_CLIENT_SECRET_HASH` | Service | 默认 `{noop}local-dev-client-secret`；正式部署覆盖为独立的编码密钥 |
| `DEFAULT_ADMIN_ENABLED` | Service | `false` |
| `DEFAULT_ADMIN_USERNAME / DEFAULT_ADMIN_PASSWORD` | Service | `admin / 空` |
| `MANAGER_PUBLIC_ORIGIN` | Service | `http://localhost:8080`；Vite 开发改为 5173，不带路径或尾斜杠 |
| `BASE_URL` | Service（系统目录） | `http://localhost:`；与后缀直接拼接 |
| `MANAGER_UI_URL_SUFFIX` | Service（系统目录） | `8080/baosys-manager/`；Vite 开发为 `5173/baosys-manager/` |
| `VITE_MANAGER_UI_BASE_URL` | 前端构建 | 其他子系统必填 Manager 完整 UI 基址；Manager 默认从当前 Origin 和 Vite base 推导 |
| `BAOSYS_SYSTEMS_CONFIG` | Service | `classpath:baosys-systems.yml`；可改为完整外部目录文件 URI |
| `GATEWAY_PORT` | Web | `8080` |
| `GATEWAY_TRUSTED_PROXIES` | Web | 默认空；设置为 Nginx 连接源 IP 的精确 Java 正则 |
| `MANAGER_SERVICE_URL` | Web | `http://localhost:9090` |
| `JWT_ISSUER` | 两者 | 默认均为 `http://localhost:9090/baosys-manager`，本地无需设置；覆盖时两者保持一致 |
| `JWT_JWK_SET_URI` | 两者 | 默认均为 `http://localhost:9090/baosys-manager/oauth2/jwks` |

目录文件构建时从根目录打包；修改后重新构建，或用 `BAOSYS_SYSTEMS_CONFIG=file:/config/baosys-systems.yml` 覆盖并重启。保留 `MGR` 及其接口权限；每项必须配置 `ui-base-url` 和 `home-path`。各系统基址由 `BASE_URL` 与相应 `*_UI_URL_SUFFIX` 拼接，MGR 基址的 Origin 必须与 `MANAGER_PUBLIC_ORIGIN` 一致；`home-path` 相对于子系统根目录；回跳白名单直接来自该目录，不再使用 `SHARED_LOGIN_ALLOWED_ORIGINS`。平台默认仅登记 MGR；其他子系统需单独部署并接入共享登录。

## 测试与打包

```powershell
# 默认单元测试（不含 *IntegrationTest，不需要 Docker；含 Mockito 的模块自动可移植挂载 byte-buddy-agent）
mvn test "-Dskip.frontend=true"
# 完整核心后端测试：单元 + 网关 + Testcontainers PostgreSQL 集成测试
mvn -Pintegration-tests verify "-Dskip.frontend=true"
# 跨平台运行时依赖边界检查（加 --examples 同时检查 examples/notes 三模块）
node scripts/check-dependency-isolation.cjs --examples
# 前端类型检查和生产构建（格式检查按变更文件范围执行，不改写无关文件）
npm --prefix baosys-manager-ui run build
# 模拟 API 浏览器行为测试：登录回跳、默认系统表单、兜底页及同源双标签页认证
# 本地默认 Edge，CI 默认 Chromium，可通过 PLAYWRIGHT_CHANNEL 覆盖
npm --prefix baosys-manager-ui run test:browser
# 包含前端的完整打包（核心模块）；加 -Pexamples 同时打包最小第二子系统；verify 同时复制应用 Jar 到 out
mvn clean verify
# 构建/启动生命周期回归：临时应用、测试密钥，不连接数据库
node --test scripts/tests/lifecycle.test.cjs
```

仓内 GitHub Actions 流水线见 [ci.yml](../.github/workflows/ci.yml)，固定使用 Temurin JDK 25、Node `22.4.0` 与 Playwright Chromium，并按成本分层：

- PR 必跑：核心后端及 `examples/notes` 单元与 PostgreSQL 集成测试、跨平台依赖隔离检查、`lifecycle.test.cjs`、Manager UI 与 Notes UI 的 `npm ci`/构建以及模拟 API 浏览器回归（不以 `mvn test` 替代完整验证）。
- `main` 分支推送、tag 及手动 `workflow_dispatch`（或带 `run-e2e` 标签的 PR）：执行包含前端在内的完整打包（`mvn -B -Pexamples verify -DskipTests`），再运行真实 Nginx TLS 单系统与双系统端到端烟测（`proxy.test.cjs` 与 `dual-system.test.cjs`）。

生命周期回归需要 PATH 中的 JDK 25、Maven 和 Node；Maven 使用离线模式，因此先运行 `mvn clean verify` 缓存包括 Clean Plugin 在内的构建插件（CI 的核心后端步骤也会执行 clean）。Windows 默认验证 BAT/PowerShell，Linux 验证 Bash；Windows 如需同时验证 Git Bash，先设置 `BAOSYS_TEST_BASH` 为 `bash.exe` 的完整路径。测试在 `.run/lifecycle-tests/` 内创建带空格的隔离目录，结束后清理。

产物：

- `baosys-manager/baosys-manager-service/target/baosys-manager.jar`
- `baosys-manager-web/target/baosys-manager-web.jar`

部署时分别运行 `java -jar <应用Jar路径>`，Web Jar 已包含前端资源，无需 Vite。本地打包运行时把 `MANAGER_PUBLIC_ORIGIN` 改回 `http://localhost:8080`；正式环境设为浏览器实际 HTTPS Origin。当前共享登录 Cookie 为 `HttpOnly`、`SameSite=Lax` 且未设置 `Secure`（适用于本地与测试节点；如部署到公网 HTTPS 生产环境，需按需补充可配置的 `Secure` 属性并显式启用）。两个进程配置相同 issuer 和可访问的 JWKS 地址；容器中将数据库、Service 和 JWKS 地址改为实际网络地址。

首次部署只执行 V1；部署后结构变更新增 V2 及后续迁移，不再改已执行的 V1。

## 定时清理与排错

### Java 日志

Manager Service/Web 使用相同的 Logback 配置：默认 INFO，
同时写控制台和 UTF-8 文件，包含时间、应用名、线程、日志类及 MDC traceId；没有 traceId 时显示 `no-trace`。
追踪标识与受管任务传播由 `baosys-common` 提供；网关请求传播位于 `baosys-common-gateway`，Servlet 请求和 MVC 异步传播位于 `baosys-common-resource`；日志配置负责显示。详见 [公共基础组件](../baosys-common/README.md)。

默认文件为工作目录下的 `${spring.application.name}.log`；使用启动脚本时位于 `.run/`。
可通过 `LOGGING_FILE_PATH`（`logging.file.path`）或 `LOG_PATH` 指定目录，各应用仍使用独立文件名；
`LOGGING_FILE_NAME`（`logging.file.name`）可指定完整文件路径。多个应用不要使用同一个完整文件名。

日志每天或达到 10MB 时滚动，归档压缩为 `.日期.序号.gz`，保留 7 天，单应用归档总量上限 1GB。
可通过 `logging.logback.rollingpolicy.max-file-size`、`max-history`、`total-size-cap` 覆盖，
例如环境变量 `LOGGING_LOGBACK_ROLLINGPOLICY_TOTAL_SIZE_CAP=2GB`。
日志级别使用 `logging.level.root` / `logging.level.<包名>`，格式使用 `logging.pattern.console` / `logging.pattern.file` 覆盖。

V1 创建 `cleanup_inactive_user_login_sessions()`，但不自动安排执行。需要清理到期会话时，配置数据库调度每五分钟调用 `SELECT manager.cleanup_inactive_user_login_sessions();`（自定义 schema 时相应替换）。使用 pg_cron 可参考 [调度脚本](../baosys-manager/baosys-manager-service/src/main/resources/db/scheduler/pg_cron_user_login_cleanup.sql)，需先安装并启用扩展；调度时间以数据库调度器时区为准。每次最多处理 100 个账户，先锁账户并跳过忙碌账户；根据积压量调整执行频率。函数名和 pg_cron 任务名保留兼容，但不再按一天未更新删除会话。

| 现象 | 检查 |
|---|---|
| Service 启动失败 | 数据库连接、JWK 文件、客户端编码密钥，以及管理员密码是否齐全 |
| 登录或刷新返回 403 | 启用 CSRF 时网关 CSRF Cookie 与请求头是否匹配 |
| 接口返回 401 | 两端 issuer、JWKS 可达性、Cookie 和 Token 有效期 |
| 已登录但管理接口返回 403 | 账号是否同时拥有 MGR 和对应接口权限 |
| 网关连接下游失败 | Service 是否启动、MANAGER_SERVICE_URL 是否正确 |
| 集成测试找不到 Docker | 启动 Docker Desktop，确认 docker version 可连接服务端 |
| 修改公共模块后启动仍用旧代码 | 在根目录重新执行 install 后重启服务 |

本地数据库容器用 `docker stop baosys-postgres` 停止、`docker start baosys-postgres` 恢复。

浏览器测试在本机默认使用已安装的 Edge，CI 环境默认使用 Chromium；其他环境可设置 `PLAYWRIGHT_CHANNEL=chromium` 并在 UI 目录执行 `npx playwright install chromium`。测试在本机 5178 端口启动独立 Vite 服务，覆盖真实 Cookie、Web Locks、跨标签页通知和自动重试；该套件使用模拟 API，不替代后端 PostgreSQL 集成测试或真实 Nginx/双系统端到端烟测。生产协调依赖同源和浏览器能力，无 Web Locks/可用存储时降级为单页协调。

生产导航回归另在 `.run/manager-navigation/` 构建默认与显式 Manager 地址两份产物，通过浏览器请求拦截将默认产物加载到两个测试域名，验证 Hash 登录回跳、连续退出和嵌套返回地址。它使用真实前端产物与模拟 API，不验证真实 TLS、Nginx 或后端登录链路。

`tests/request-contract.spec.js` 使用同一请求层覆盖 HTTP/业务失败、异常响应、超时、断网、401 重试与旧错误构造兼容；认证协调测试另检查账号切换和登录失效错误保持原类型，页面测试检查一次失败只提示一次。

`tests/session-state.spec.js` 覆盖首次恢复、切回标签的 503/断网/403 重试、失效登录、用户/目录一致发布、同源换号与同主机不同端口的 Cookie 变化；`tests/list-request-order.spec.js` 使用受控响应顺序验证最新筛选的结果、错误、loading 和离页清理。跨端口用例使用浏览器真实 Cookie、隔离的 localStorage 与显式 visibilitychange，API 为测试替身，不代表跨端口刷新锁或完整第二子系统已验收。


## 按路径部署与子系统接入

Manager 打包入口为 `http://localhost:8080/baosys-manager/`。从 Vite 切回打包运行时，
同时恢复 `MANAGER_UI_URL_SUFFIX=8080/baosys-manager/`。路径不带尾斜杠时，Web 会保留查询参数并补齐。
Manager 前端默认从当前 Origin 和 Vite base 推导登录/退出基址，同一默认产物可在相同路径下部署到不同主机。只有需要固定 Manager 地址时，才在构建前设置 `VITE_MANAGER_UI_BASE_URL`；该覆盖不能通过 Java 运行时变量修改，也不自动调整 Service 的目录或 Origin 配置。
生产配置：`BASE_URL=https://example.com`、`MANAGER_PUBLIC_ORIGIN=https://example.com`、
`MANAGER_UI_URL_SUFFIX=/baosys-manager/`、`CAT_UI_URL_SUFFIX=/baosys-xxxx/`。
前缀与后缀按字符串原样拼接，修改后重启 Service。旧 `CAT_UI_BASE_URL` 和 `VITE_MANAGER_ORIGIN` 不再使用。

默认拓扑是浏览器 → Nginx（TLS）→ Manager Web 或 Manager Service。业务 API 经 Web 的 Gateway，OAuth2/OIDC 协议端点直接进入 Service；共享登录仍使用 Vue 登录页和 HttpOnly Cookie。Web 的 OAuth 登录模式保持关闭。

### 路由

将 [nginx-path-routing.conf](nginx-path-routing.conf) 放入公开域名的 TLS `server` 块，替换其中的上游地址。证书、域名和默认虚拟主机由部署配置提供。8080/9090 只允许可信代理或内部调用方访问，不开放给公网客户端。

以 `JWT_ISSUER=https://example.com/baosys-manager` 和默认 context 为例：

| 公网路径 | 上游处理 |
|---|---|
| `/baosys-manager/oauth2/**` | Service，保留路径，包括 authorize、token、jwks、revoke、introspect |
| `/baosys-manager/.well-known/openid-configuration` | Service，保留路径，OIDC Discovery |
| `/.well-known/oauth-authorization-server/baosys-manager` | Service，映射到 `/baosys-manager/.well-known/oauth-authorization-server`，OAuth Metadata |
| `/baosys-manager/userinfo` | Service，精确匹配 |
| `/baosys-manager/connect/logout` | Service，精确匹配 |
| `/api/baosys-manager/**` | Web，保留路径，Gateway 再剥离 `/api` |
| 其他 `/baosys-manager/**` | Web，剥离 UI 前缀 |

两个 Discovery 地址不同：OIDC 在 issuer 后追加后缀；OAuth Metadata 把 issuer 的路径放在 well-known 后缀后面。裸根 `/.well-known/openid-configuration` 和 `/.well-known/oauth-authorization-server` 不是此部署的发现地址。不要把整个 `/baosys-manager/` 转发到 Service。修改 context 或 issuer 路径时同步调整这份路由表。

### 运行配置与代理头

| 配置 | Service | Web |
|---|---|---|
| `JWT_ISSUER` | `https://example.com/baosys-manager` | 同 Service |
| `JWT_JWK_SET_URI` | `http://127.0.0.1:9090/baosys-manager/oauth2/jwks` | 同 Service，或 Web 可达的内部地址 |
| `MANAGER_PUBLIC_ORIGIN` | `https://example.com` | — |
| `BASE_URL` | `https://example.com` | — |
| `MANAGER_UI_URL_SUFFIX` | `/baosys-manager/` | — |
| `MANAGER_FORWARD_HEADERS_STRATEGY` | `framework`（本地默认 `none`） | 不读取此变量，保持 `none` |
| `GATEWAY_TRUSTED_PROXIES` | — | Nginx 到 Web 的连接源 IP，使用精确的 Java 正则表达式 |
| `MANAGER_SERVICE_URL` | — | `http://127.0.0.1:9090`，或内部 Service 地址 |

公开 issuer 与内部 JWKS 读取地址作用不同。令牌、Discovery 和客户端使用公开 issuer；内部验签端可以直连 Service 取公钥，不必经公网回环。私钥仍由 Service 的 `JWT_JWK_SET_LOCATION` 加载。

`MANAGER_FORWARD_HEADERS_STRATEGY` 只影响 Service，可与 `GATEWAY_TRUSTED_PROXIES` 一起放入一键启动脚本共享的环境。不要把通用的 `SERVER_FORWARD_HEADERS_STRATEGY=framework` 同时注入两个进程：它会覆盖 Web 的策略并移除需要转发的头。

Nginx 模板覆盖 `X-Forwarded-For/Host/Proto/Port`，清除客户端的 `Forwarded`、`X-Forwarded-Prefix` 和 `X-Forwarded-Ssl`。所有 location 继承同一组头；若在某个 location 新增 `proxy_set_header`，需要完整重复这一组，因为 Nginx 不会逐项合并父级配置。模板假设 Nginx 监听端口就是公开端口；存在额外端口映射时，将 `X-Forwarded-Port` 改为真实公开端口。

当前依赖为 **Spring Cloud Gateway 5.1.0**，处理方式如下：

- Service 使用 Spring 的 `ForwardedHeaderFilter` 还原公开请求地址，且只从可信网络接收请求。
- Web 保留 `server.forward-headers-strategy=none`，并开启 `spring.cloud.gateway.server.webflux.httpserver.customizer-enabled=true`。设置非空 `GATEWAY_TRUSTED_PROXIES` 后，由 Gateway 自己的 Netty customizer 检查连接源，再还原入站地址；无须另开 Boot 的 `native` 或 `framework`。
- Web 关闭 Gateway 的 `forwarded` 过滤器，并启用 `x-forwarded`（同时设置 `prefix-enabled: false` 与 `*-append: false`）：Gateway 5 在关闭 `x-forwarded` 时会注册 `RemoveXForwardedHeadersFilter` 剥离全部 `X-Forwarded-*` 头；启用后则可将 Netty 还原后的单值代理头干净透传给 Service，且不会把 `StripPrefix` 产生的 `/api` 作为 `X-Forwarded-Prefix`。

同机 Nginx 通过 IPv4 loopback 连接 Web 时，可以设置 `GATEWAY_TRUSTED_PROXIES=127\.0\.0\.1`。容器部署填写 Web 实际看到的代理源 IP；多个地址使用明确的正则分支。默认值为空，不使用 `.*`。该配置控制代理头解析，不能代替网络访问边界。

以上按 Spring Cloud Gateway 5.1.0 实现核对；升级 Gateway 后重新验证入站 customizer 和出站过滤器的行为。Spring Boot 的通用解析选项见 [Spring Boot 代理配置文档](https://docs.spring.io/spring-boot/how-to/webserver.html#howto.webserver.use-behind-a-proxy-server)，Nginx 头继承规则见 [官方说明](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_set_header)。

### 独立 OAuth 客户端

第三方应用注册独立客户端，不能复用共享登录使用的 `baosys-web` 身份。以下为 Service 外部配置 `clients.yml` 的结构，通过 `SPRING_CONFIG_ADDITIONAL_LOCATION=file:./clients.yml` 加载，实际密钥由部署环境提供：

```yaml
spring:
  security:
    oauth2:
      authorizationserver:
        client:
          partner:
            registration:
              client-id: partner
              client-secret: ${PARTNER_CLIENT_SECRET_HASH}
              client-authentication-methods: [client_secret_basic]
              authorization-grant-types: [authorization_code, refresh_token]
              redirect-uris: [https://partner.example.net/oauth/callback]
              post-logout-redirect-uris: [https://partner.example.net/signed-out]
              scopes: [openid, profile]
            require-proof-key: true
            require-authorization-consent: false
```

客户端从公开 Discovery 读取协议端点，使用 `state`、PKCE S256 和 OIDC `nonce` 发起授权，服务端使用自己的密钥兑换 code。认证中心全局强制所有授权码请求携带 PKCE `S256`（拒绝无 PKCE 或 `plain` 方式）。密钥摘要遵循 Spring 的 `{bcrypt}…` 等编码格式，是否需要同意页由接入约定决定。这里没有开启动态客户端注册，也不要求内部 Web 网关启用 OAuth 登录。若某个业务网关显式启用 `baosys.security.gateway.browser-oauth2-enabled=true`，该网关发起授权时自动附加 PKCE `S256`，且资源服务器鉴权仅读取显式 `Authorization` 头与自身 OAuth2 WebSession，不再回退读取共享 `BAOSYS_ACCESS_TOKEN` Cookie，与内部默认共享 Cookie 模式严格互斥。

未登录时，授权端点跳到同一公开来源的 Vue 登录页；登录完成返回授权端点，再由授权服务器校验注册的 `redirect_uri` 并跳往第三方域名。共享登录接口本身仍拒绝异主机返回地址；它只额外允许返回本平台的精确授权端点。异域 OAuth 回调不依赖跨域 Cookie。

UserInfo 使用该 OAuth 授权签发的 Access Token。OIDC 登出使用当前授权的 ID Token 和注册的 `post_logout_redirect_uri`；刷新返回新的 ID Token 时，客户端应更新保存的值。OIDC 登出与平台共享登录退出是两条不同的生命周期，不应把一次 OIDC 回调视为已经清除平台共享 Cookie。

### 可重复的真实链路验证

前置条件：JDK 25、Maven 3.9+、Node 22.4+、Docker、已安装的 UI 依赖，以及 Edge（或通过 `PLAYWRIGHT_CHANNEL=chromium` 选择已安装的 Chromium）。在仓库根目录执行：

```sh
docker pull nginx:1.28-alpine
docker pull postgres:17-alpine
# 1. 单系统反代 + TLS + OAuth 2.1/OIDC 端到端烟测
mvn -pl baosys-manager/baosys-manager-service,baosys-manager-web -am package -DskipTests
node --test scripts/tests/proxy.test.cjs
# 2. 双系统（Manager + DEMO Notes、双网关 CSRF、同源多标签并发刷新/换号/登出）端到端烟测
mvn -Pexamples verify -DskipTests
node --test scripts/tests/dual-system.test.cjs
```

[单系统代理脚本](../scripts/tests/proxy.test.cjs) 与 [双系统端到端脚本](../scripts/tests/dual-system.test.cjs) 均启动隔离 PostgreSQL 17、真实 Nginx 1.28 TLS、实际打包产物和浏览器；使用临时签名密钥、自签证书与 `.test` 域名，不改系统 hosts 或全局证书信任。日志与临时文件分别位于 `.run/proxy-tests/` 和 `.run/dual-system-tests/`，退出时清理本次创建的容器和进程。

[Gateway 代理头回归](../baosys-manager-web/src/test/java/baosys/managerweb/security/GatewayForwardingIntegrationTest.java) 使用真实 Netty 连接，分别检查入站 HTTPS 主机/端口与客户端地址还原、下游头保持单值且不附加 `/api` 前缀，以及无代理头时本地 HTTP 行为。

代理脚本还将 `tests/request-harness.html` 单独构建到临时目录，由测试 Nginx 托管，调用真实新增账户 API 制造重名冲突，核对前端 `RequestError` 与后端 409 响应中的业务码和 traceId 一致。此测试页面不会打入正常 `dist/` 或 Web 包。

OAuth 浏览器用例失败时输出当前地址、页面 JavaScript 异常及正文，并在本次临时目录保留 `oauth-failure.zip`，可用 Playwright trace viewer 排查；测试不自动重试失败用例。

以上脚本覆盖公开 Discovery/JWKS、伪造代理头、普通共享登录/退出、PKCE S256 授权码与刷新、异域回调、UserInfo、OIDC 登出、共享登录返回地址约束，以及 Manager + `DEMO` Notes 的真实双系统入口/操作权限、稳定 `account_id`、双网关 CSRF 隔离、同源多标签并发刷新与统一退出。当前测试节点不启用 Cookie `Secure` 属性，上述代理测试不代表 Cookie `Secure` 属性验收。

### 子系统接入

完整的新增子系统接入步骤、模块规范、配置清单与验收要求见 [新子系统接入规范](subsystem-integration-guide.md)（可直接作为开发者与 AI 接入新子系统的执行依据），可运行最小第二子系统样例见 [examples/notes/](../examples/notes/README.md)（系统编码 `DEMO`，仅在 `-Pexamples` 下参与构建，不进入默认生产目录与默认启动组）。

核心要点速览：

- 网关 CSRF 开关为 `baosys.security.gateway.csrf-enabled`（默认 `false`，通过 `CSRF_ENABLED=true` 开启）；每个业务网关配置独立 `csrf-path=/api/baosys-xxxx/csrf` 与独立 `csrf-cookie-name=BAOSYS-APP-XSRF-TOKEN`。
- 前端调用 `createRequests` 时将业务写请求指向自身网关 `csrfPath`，并将 `authCsrfPath` 指向 Manager 网关的 `/api/baosys-manager/csrf`（用于 `/browser-auth/refresh`）；构建时通过 `VITE_MANAGER_UI_BASE_URL` 指定 Manager 基址。
- 本地跨端口仅共享 Cookie，不共享 `localStorage`、`BroadcastChannel` 或 Web Locks；生产等价联调统一采用同源按路径部署。

### 单机一键 CI/CD 与运行环境部署

面向小团队希望在单台 Linux 服务器上同时搭建自动化构建（Jenkins）与本机应用运行环境（可选内置 PostgreSQL 17 + Nginx 路径路由）的场景，仓库根目录提供了独立自包含的 [cicd/](../cicd/README.md) 部署包，支持 **Webhook 推送触发** 与 **SCM 定时轮询** 双模式、**以安装目录名（`INSTALL_DIR`）自动隔离 Docker 命名空间/网络/镜像**（支持同机多套并存）、安装前目录存在二次确认与端口占用硬拦截、自动生成强密码与持久化签名密钥、以及历史镜像秒级回滚。

公共 SPA、前端请求包、Logback 片段、构建和运维基线见 [公共基础设施](shared-infrastructure.md)。
