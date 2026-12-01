# BaoSys 基座改进与演进计划

计划日期：2026-11-28。最近更新：2026-12-01。代码基线：`e8e43fe`。状态：T01～T03、T05～T10（含 T08.5）已全部完成，验证范围与限制见对应交付记录；T04 按用户要求跳过。

本计划综合全工程质量评估及《问题.md》的逐项核验，供后续 GPT 按批次实施。目标是让 BaoSys 成为代码简洁、边界清楚、容易接入新业务的小团队开发基座。每次只实施用户指定的任务，并记录实际完成情况。

文件路径均相对于仓库根目录；下文链接指向现有实现。执行时先检查当前代码和工作区，若问题已修复或实现发生变化，更新对应条目，不重复修改。本文是用户明确要求的执行计划；实现完成后，将稳定行为同步到现有主题文档，本文件只保留完成状态和验证索引。

## 1. 目标与代码品味

保留现有 Java 17、Spring Boot、Vue/TypeScript 技术路线，以及 API、Service、MVC、WebFlux 的职责划分。此次演进优先解决开发者实际会遇到的接入、部署、状态恢复和排障问题。

后续实现遵循以下约束：

1. **职责只有一个归属。** API 模块保存契约，应用服务组织业务，基础设施负责实现；公共模块不反向依赖 Manager，不混入业务实体或数据库访问。
2. **从真实重复中抽象。** 两个消费方确有相同语义时再提取公共能力；不新增通用 CRUD 引擎、万能配置中心、空接口或只有一个实现且无替换需求的工厂。
3. **状态少而明确。** 可计算的信息不另存一份；请求版本、身份状态、导航状态各自有清楚的生命周期，避免永久布尔锁和互相补偿的 watcher。
4. **优先完善现有扩展点。** 复用现有配置对象、自动配置退让、请求工厂、页面状态组件与路由元信息，不建立第二套认证、权限或错误处理体系。
5. **公共契约按兼容方式演进。** 新增字段不顺手改名旧字段；旧令牌、Cookie、数据库及消费方的过渡行为必须明确。不能用登录记录 ID 冒充账户 ID。
6. **少量配置解决明确场景。** 区分本地默认值、前端构建参数和后端运行时参数；同一部署选择尽量使用同一个环境变量，不堆叠意义重复的开关。
7. **修改围绕可观察行为。** 测试验证故障场景、接口结果和模块边界；不为了覆盖率编写复制实现的测试，不在功能修改中顺手全仓格式化或重命名。
8. **文档如实描述状态。** 未运行的测试、模拟接口测试、真实数据库测试和部署联调分别记录。遵守已有中英文文档、注释和前端规范。

暂不引入角色/组织/多租户、分布式会话平台、跨域 Cookie 共享、跨端口刷新桥、公共包发布平台或技术栈大版本升级。它们由具体业务需求另行驱动。

## 2. 已核实的事实与适用范围

| 事项 | 当前判断 | 本计划中的处理 |
| --- | --- | --- |
| 模块隔离、统一响应、追踪、事务与审计 | 已有有效实现，应保留 | 增量改善，继续验证依赖边界 |
| 根 Maven `initialize` 清空 `out`，本地密钥及日志也放在其中 | 原问题已由 T01 修复；运行文件改用 `.run`，保留旧文件 | T01 已完成，保留生命周期回归 |
| 生产前端默认 Manager URL 是 localhost | 原问题已由 T02 修复；默认使用当前 Origin 与 Vite base | T02 已完成，保留默认与显式配置的生产构建回归 |
| Hash 回跳后 `navigating` 不复位 | T02 已移除永久标记；首屏失效、回跳及连续退出已通过真实浏览器验证 | T02 已完成，保留导航生命周期回归 |
| OAuth 公网协议路径未在当前 Nginx 模板中分流 | 原缺口已由 T03 补齐，真实 Nginx/TLS 链路通过 | T03 已完成，保留协议路由与异域客户端回归 |
| 共享登录 Access/Refresh Cookie 不带 Secure | 确认；属于 HTTPS 部署约束，缺少它不等于无法登录 | T04 提供显式部署配置 |
| CSRF Cookie 的 Secure | Spring Security 6.5.6 依据 TLS 信息；HTTP 回源即使还原 HTTPS URI，默认仍不带 Secure | T04 独立验证网关 Cookie |
| Host-only Cookie | 单主机、按路径部署的合理选择 | 保持不设置 Domain，不扩大 Cookie 范围 |
| 代理头策略未在仓库显式设置 | T03 已明确 Service 解析、Gateway 可信代理与下游转发策略 | T03 已完成，按部署拓扑显式配置；Cookie 属性仍由 T04 验收 |
| JWT `sub` 为登录记录 ID，二开需要稳定账户身份 | T07 已新增字符串 `account_id` 与公共读取入口，保留旧令牌过渡和原会话语义 | T07 已完成，T09 复用该契约记录业务归属 |
| 公共请求层丢弃业务 code、traceId；身份复核失败后状态不清楚 | T05 保留错误元数据；T06 明确身份复核、恢复及请求时序 | T05、T06 已完成，保留错误契约与状态恢复回归 |
| 第二子系统完整接入和持续回归 | T09 已交付真实可运行样例 `examples/notes/` 及双系统 E2E；T10 已接入分层 CI、统一工具链并校准中英文文档 | T09、T10 已完成 |

必须保留两条认证链路的区别：Manager 普通登录通过 `/api/baosys-manager/v1/browser-auth/**`，不要求浏览器直连 9090；标准 OAuth 授权码流程才需要浏览器访问公开授权端点。内部系统同主机限制不等于第三方 OAuth 客户端回调也必须同主机。

本轮此前验证记录：前端类型检查与生产构建通过；显式加载 Mockito agent、排除依赖 Docker/真实回环端口的用例后，121 项后端测试通过。数据库集成测试和完整浏览器联调未完成。该记录不是全量回归通过证明，也不能替代实施后的验证。

## 3. 实施顺序与状态

每个编号是一项可独立审查的交付。存在依赖的任务按顺序推进；范围较大的任务允许拆成多个保持测试通过的小提交。

| 编号 | 交付 | 依赖 | 状态 |
| --- | --- | --- | --- |
| T01 | 构建产物、运行文件和应用打包边界 | 无 | 已完成（2026-11-28，验证范围见下文） |
| T02 | 前端生产基址及 Hash 导航修复 | 无；测试前保护现有运行文件 | 已完成（2026-11-29，验证范围见下文） |
| T03 | 公网 OAuth/OIDC 路由及代理配置 | T02 | 已完成（2026-11-29，验证范围见下文） |
| T04 | HTTPS Cookie 配置 | T03；组件级开发可提前 | 已跳过（2026-11-29，按用户要求，未实施/验收） |
| T05 | 前端统一错误契约 | 无 | 已完成（2026-11-29，验证范围见下文） |
| T06 | 身份复核、恢复与列表请求时序 | T05 | 已完成（2026-11-30，验证范围见下文） |
| T07 | 稳定账户身份契约 | 无；T09 前完成 | 已完成（2026-11-30，验证范围见下文） |
| T08 | 目录与输入契约一致性 | T05 | 已完成（2026-12-01，验证范围见下文） |
| T08.5 | OAuth 2.1 强制 PKCE 与网关双模式互斥（方案 C） | T08 | 已完成（2026-12-01，验证范围见下文） |
| T09 | 最小第二子系统及真实链路 | T01～T08.5，除用户明确跳过的 T04 | 已完成（2026-12-01，验证范围见下文） |
| T10 | CI、工具链及文档校准 | T01 后建立基础检查，T09 后补完整链路 | 已完成（2026-12-01，验证范围见下文） |

当前按用户选择跳过 T04，其余全部演进任务（T01～T03、T05～T10，含 T08.5）已完成。跳过不代表 T04 对应实现或验收已完成。

## 4. 第一阶段：构建、导航与生产入口

### T01：分离构建产物和运行文件

**依据与入口：** [根 POM](../pom.xml)、[Linux 启动脚本](../startup.sh)、[Windows 启动脚本](../startup.bat)、[日志公共配置](../baosys-common/src/main/resources/baosys/logging/logback-common.xml)。

**设计与修改：**

- 移除普通 `initialize` 对 `out` 的整体删除。构建清理归入明确的 clean 生命周期，只清理可识别的构建产物；迁移期禁止递归删除仍可能含旧密钥、日志的 `out`。
- `out/` 只存可再生成的应用产物。复用已忽略的 `.run/` 保存本地密钥与日志；启动脚本通过绝对路径找到 JAR，从独立运行目录启动。
- 尊重调用方已经配置的 `JWT_JWK_SET_LOCATION` 和日志位置；未配置时才采用本地默认值。保持每个应用独立日志文件，不改变现有滚动策略。
- 旧 `out/signing-jwks.json` 的迁移必须保留同一密钥：新位置为空时复制并验证一致性，保留旧文件；两处已有不同密钥时报告冲突，不自动覆盖或重新生成。
- 应用模块显式启用共用的产物收集执行，根 POM 不再按两个 Manager artifactId 维护白名单。公共库不收集为可运行应用。
- 启动脚本仍只管理自己创建的进程；保留任一应用退出时停止本次启动组的行为，不扩展为进程管理平台。

**验收：**

- 普通测试、打包和 clean 不删除运行密钥、日志；重建并重启后仍使用原密钥。
- 两个平台的脚本均支持带空格路径及显式外部配置，启动失败能正确退出并清理自己启动的进程。
- 新增应用能沿用产物收集方式；默认 Manager 构建、启动不会误启动样例或过期应用 JAR。

**交付记录（2026-11-28）：**

- 已移除 `initialize` 的整体删除及 artifactId 白名单；应用在 `build/plugins` 显式启用共用收集配置，`verify` 复制应用 JAR，`clean` 只删除同名输出文件。根 POM 与两个应用 POM 已调整。
- 启动入口默认选择两个 Manager JAR，也支持显式文件名列表；从 `.run` 运行，尊重已有密钥、日志及管理员环境配置。旧密钥复制校验后保留，冲突拒绝启动。Windows 实现移至 [startup.ps1](../scripts/startup.ps1)，BAT 仅转发参数；密钥生成改用 JDK 17 直接执行 [GenerateSigningKey.java](../scripts/GenerateSigningKey.java)，不再依赖 JShell。
- [生命周期回归](../scripts/tests/lifecycle.test.cjs) **11 项通过**：Windows BAT/PowerShell 5 项、Windows Git Bash 5 项、隔离 Maven Reactor 1 项。覆盖带空格路径、显式应用组、过期 JAR 排除、旧密钥迁移/冲突/空文件、外部配置优先、新密钥可签名与复用、成功或失败退出时清理本次进程且保留其他 JVM，以及 `test → package → verify → clean → verify → 重启` 后密钥和日志保持。
- 实际工程 **10 个 Maven 模块打包通过**：`mvn -B -o -ntp verify -DskipTests "-Dskip.frontend=true" "-Doutput.directory=$PWD/.run/t01-build/out"`（PowerShell）。隔离输出仅包含两个应用 JAR，与各模块 `target` 产物逐一哈希相等。此项复用了已有前端产物，未重跑业务测试或前端构建，不代表完整发布回归。
- 原 `out` 中的密钥和两份日志哈希保持不变，未启动真实 Manager 或操作业务数据库。Bash/PowerShell 语法、文档相对链接与 `git diff --check` 已检查。中英文启动、环境变量及公共构建文档已同步；日志滚动实现未改动。
- 验证边界：Bash 行为在 Windows Git Bash 上验证，尚未在原生 Linux 运行；未人工验证终端 Ctrl+C，也未执行数据库/浏览器联调。启动回归使用真实限时 JVM 测试应用，非真实业务启动。复现命令与前置条件见 [启动与部署](development.md)。本次交付保留为工作区修改，未提交或推送。

### T02：修复前端生产基址和 Hash 导航

**依据与入口：** [生产环境文件](../baosys-manager-ui/.env.production)、[登录跳转工具](../baosys-manager-ui/src/utils/loginRedirect.ts)、[登录页](../baosys-manager-ui/src/views/login/LoginView.vue)、[退出页](../baosys-manager-ui/src/views/login/SignOutView.vue)、[导航测试](../baosys-manager-ui/tests/subsystem-navigation.spec.js)。

**设计与修改：**

- Manager 默认使用当前 Origin 加 Vite base；保留 `VITE_MANAGER_UI_BASE_URL` 的显式覆盖能力，并在文档标明它是构建时变量。
- 同一份默认前端产物应能部署到不同主机名，无须仅为更换域名重新构建。不同 UI 路径仍遵守既有 base 配置，不扩大本次目标。
- 消除永久 `navigating` 状态。重复跳转通过当前目标或一次导航的生命周期处理，Hash 返回后可再次登录、退出。
- 避免跳转工具直接导入 router 造成循环依赖；优先简化状态和目标判断，不增加新的导航管理器。
- 保留完整 return URL、Hash 内参数编码、无入口权限进入已授权系统页，以及历史书签兼容行为。

**验收：**

- 同一默认构建物分别在两个非 localhost 测试域名下完成登录和退出；显式配置仍生效。
- 会话失效 → 登录 → 原 Hash 页面 → 退出，整个往返无需手动刷新。
- 无系统入口权限账号连续完成两次登录/退出，第二次退出不被旧标记拦截。
- 重复点击不产生循环跳转；嵌套查询参数和 Hash 不丢失。

**交付记录（2026-11-29）：**

- 已移除 `.env.production` 中固定的 localhost 基址。默认构建沿用当前 Origin 与 Vite base，保留 `VITE_MANAGER_UI_BASE_URL` 的构建时显式覆盖；部署变量的生效时机及与 Service 配置的边界已同步到中英文文档。
- `loginRedirect.ts` 移除永久 `navigating` 标记，统一按当前应用与目标页去重。回归另发现并修复首屏会话失效时“地址已进入登录 Hash，但页面未渲染”的问题：[App.vue](../baosys-manager-ui/src/App.vue) 将现有 Router 的导航作为回调传入，同页登录直接由 Router 驱动；跨应用仍使用浏览器导航。工具不导入 Router 实例，不新增导航状态或管理器。
- **完整浏览器回归 35 项通过**：认证协调 11 项、[生产导航](../baosys-manager-ui/tests/production-navigation.spec.js) 5 项、[页面与导航](../baosys-manager-ui/tests/subsystem-navigation.spec.js) 19 项。执行入口为 UI 目录下 `node node_modules/@playwright/test/cli.js test`，等价于 `npm run test:browser`；在 Windows/Edge 上执行，0 失败、0 跳过。
- 生产导航使用同一默认构建物验证 `https://alpha.baosys.test` 和 `https://beta.baosys.test`，覆盖首屏失效 → 登录 → 原 Hash 页面 → 退出、无入口权限账户连续两次登录/退出及重复点击；页面标记确认同页往返没有重新加载文档。独立构建验证同主机不同端口的显式 Manager 地址；已有 History/Hash 深链接测试增强了嵌套查询参数，并验证后退后可再次进入登录。
- `npm.cmd run build`（包含 `vue-tsc --noEmit` 与 Vite 生产构建）通过。本次修改的 TS、Vue、测试脚本及 README 通过 Prettier 检查；`git diff --check` 与文档相对链接已检查。临时生产测试产物位于 `.run/manager-navigation/`，正常前端产物位于 UI 的 `dist/`。
- 验证边界：浏览器加载真实生产构建物，测试域名与 API 响应由请求拦截提供；未验证真实 TLS/Nginx、后端登录或数据库链路，这些仍由后续任务完成。T01 原有修改保留；本次未部署、提交或推送。

### T03：完成公网协议路由与代理配置

**依据与入口：** [Nginx 模板](nginx-path-routing.conf)、[Service 配置](../baosys-manager/baosys-manager-service/src/main/resources/application.yml)、[Web 配置](../baosys-manager-web/src/main/resources/application.yml)、[共享登录导航](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/security/SharedLoginNavigation.java)、[授权服务器配置](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/security/AuthorizationServerConfiguration.java)。

**目标拓扑：** 公网单域名，由 Nginx 终止 TLS；业务 API 经 Gateway，协议端点直接转发到内网 Service，UI 由 Web 托管。9090 无须向公网开放。保留两条认证链路，不把普通共享登录重写为授权码登录。

以下以 issuer `https://example.com/baosys-manager`、默认 Service context 为例：

| 公网请求路径 | 上游及路径处理 |
| --- | --- |
| `/baosys-manager/oauth2/**` | Service，保留路径，覆盖 authorize、token、JWKS 等实际端点 |
| `/baosys-manager/.well-known/openid-configuration` | Service，保留路径，作为 OIDC Discovery |
| `/.well-known/oauth-authorization-server/baosys-manager` | 精确映射到 Service 的 `/baosys-manager/.well-known/oauth-authorization-server` |
| `/baosys-manager/userinfo` | Service，保留路径，支持已启用的 OIDC UserInfo |
| `/baosys-manager/connect/logout` | Service，保留路径，支持已启用的 OIDC 登出 |
| `/api/baosys-manager/**` | Gateway，保持既有路径与授权规则 |
| `/baosys-manager/**` 其他 UI 请求 | Web，按既有规则剥离 UI 前缀 |

**设计与修改：**

- 使用具体协议前缀和精确端点分流，确保优先于 UI；不把整个 Service context 或管理接口直接暴露到公网。
- 修正文档中两个裸根 discovery 地址的描述，不将它们原样转发后宣称可用。实际端点随依赖版本重新核对，不能只看 MockMvc 省略 context 的测试路径。
- 生产部署显式设置必要的代理头解析策略；Service 使用专用变量 `MANAGER_FORWARD_HEADERS_STRATEGY=framework`，避免一键启动时同时覆盖 Web。区分 Gateway 入站还原与向下游转发的行为。
- Nginx 作为可信入口，覆盖或清除客户端带入的 Forwarded 信息，正确传递公开协议、主机、端口。结合当前 Gateway 版本核对 `trusted-proxies`，不以任意来源可信作为默认方案。
- 保持公开 issuer 与内部 JWKS 访问地址分离：令牌 issuer 使用公开地址，内部服务可从内网取公钥，公开 discovery 宣告的端点须可由对应客户端访问。
- 第三方应用使用独立客户端注册与真实回调地址；测试一个异域回调案例。保留默认禁用的网关 OAuth 登录模式，不为了路由补齐强制开启或开启动态客户端注册。

**验收：**

- 真实 Nginx 链路下，普通共享登录不访问浏览器可见的 9090；授权码流程完成登录、回跳、换取令牌和刷新。
- Discovery 返回 JSON，issuer 正确，宣告的实际使用端点可达；不能返回 SPA HTML、网关 MGR 权限错误或内部地址。
- 验证 UserInfo 与 OIDC 登出路由；跨域客户端回调正常，内部共享登录的同主机约束保持有效。
- 只改代理头配置不被描述为修复所有认证问题；代理头、Cookie 和前端基址分别验收。

**交付记录（2026-11-29）：**

- [Nginx 模板](nginx-path-routing.conf) 已补齐 OAuth2、两种 Discovery、UserInfo 和 OIDC 登出的精确分流；API 继续经 Gateway，其他 UI 请求由 Web 托管。模板在同一层覆盖或清除客户端代理头，保留公开主机、协议和端口，不扩大 Service 的公开路径。
- Service 新增 `MANAGER_FORWARD_HEADERS_STRATEGY`（默认 `none`，可信 HTTPS 入口设为 `framework`）。Web 保持 Boot 解析策略为 `none`，由 Gateway 4.3.3 内置 Netty customizer 按 `GATEWAY_TRUSTED_PROXIES` 判断连接源，并关闭出站代理头重新生成，保留 Nginx 清洗后的头；默认不信任任意代理。两个专用变量可共用启动脚本的环境，无须新增过滤器或认证组件。
- **相关后端回归 30 项通过，0 失败、0 跳过**：Service 授权/共享登录与返回地址 9 项、Gateway 安全 18 项、[Gateway 代理头](../baosys-manager-web/src/test/java/baosys/managerweb/security/GatewayForwardingIntegrationTest.java) 3 项。数据库用例使用独立 Testcontainers PostgreSQL；代理头用例使用真实 Netty 连接，检查 HTTPS 地址与客户端地址还原、下游头保持单值且不附加 `/api`，以及本地 HTTP 行为。执行时显式加载 Mockito 5.17.0 agent。
- **真实 Nginx 回归 5 项通过，0 失败、0 跳过**：入口代理头清洗、两种 Discovery/JWKS 与协议错误响应、共享登录/退出、独立客户端的授权码与刷新/异域回调/UserInfo/OIDC 登出、同主机返回地址约束与 API 分流。入口为 `node --test scripts/tests/proxy.test.cjs`；使用打包后的 Service/Web、Nginx 1.28、独立 PostgreSQL 17 和 Edge，浏览器只访问公开测试来源，不访问内部服务端口。
- 回归修正了测试配置与等待条件：Gateway 代理测试使用默认关闭 OAuth 登录的生产配置；退出断言在页面完成登录导航、注销接口成功后执行，确认身份查询返回 401；OIDC 刷新后使用当前 ID Token 登出。最终相关 Maven `package` 通过；首次打包包含 `vue-tsc --noEmit` 与 Vite 生产构建，最终打包复用同一前端产物。日志分别位于 `.run/t03-verified-build.log`、`.run/t03-proxy.log`，临时测试文件在 `.run/proxy-tests/`。
- 公开 issuer/内部 JWKS、Service/Web 配置边界、第三方独立注册示例、Discovery 地址与复现命令已同步到[启动与部署](development.md#按路径部署与子系统接入)及[环境变量](environment-variables.md)的中英文正文。`git diff --check` 及相关文档的 120 个本地链接与锚点检查通过。未开启 Gateway OAuth 登录或动态客户端注册。
- 验证边界：这是本机隔离环境中的真实 TLS/数据库/浏览器链路，使用自签证书和测试域名；未部署到实际公网，也未验收生产证书、外部网络或第二子系统。测试容器和应用进程在退出时清理。Cookie Secure 的显式配置与属性验收仍属于 T04。本次保留 T01/T02 修改，未提交或推送。

### T04：提供清楚的 HTTPS Cookie 配置

**状态：已跳过（2026-11-29，按用户要求）。** 以下保留设计供后续参考，本项未实施、未验收；不阻塞本次 T05。

**依据与入口：** [共享 Cookie 构造](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/controllers/SharedLoginController.java)、[共享登录属性](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/security/SharedLoginProperties.java)、[网关 Cookie 配置](../baosys-common-gateway/src/main/java/baosys/common/security/gateway/GatewaySecurityConfig.java)、[公共安全属性](../baosys-common-security-core/src/main/java/baosys/common/security/config/SecurityProperties.java)。

**设计与修改：**

- 在已有组件配置对象中提供 Secure 的显式覆盖能力，建议统一映射一个部署变量 `COOKIE_SECURE`；该变量是本计划拟新增项，当前并不存在。
- 共享 Access/Refresh Cookie 的签发、刷新和清除使用同一构造入口。网关 CSRF Cookie 使用现有 cookie customizer，不另造 Cookie 基础框架。
- 未显式配置时保留本地 HTTP 可用性及框架既有默认判断；正式 HTTPS 部署显式设为 true。配置不能因空值绑定产生意外覆盖。
- 保持 Host-only、现有 Cookie 名称、Path、HttpOnly、SameSite=Lax 和 Refresh Cookie 路径。不新增 Domain 配置来变相支持跨子域登录。
- 不能只设置 Servlet Session Cookie 属性并宣称自定义 Access/Refresh Cookie 已修复；如 OAuth 流程产生 Session，则单独核对其属性。

**验收：**

- 本地 HTTP 登录、刷新和退出正常；HTTPS 经 HTTP 回源时，Access、Refresh、已启用的 CSRF Cookie 均符合配置。
- 同时验证真实 Set-Cookie 及浏览器行为；退出清除正确，不遗留不同 Path 的同名 Cookie。
- 保留此前无端口验证的三种场景：HTTP 回源、只还原 HTTPS URI、实际 TLS 信息；证明显式配置覆盖了代理拓扑的差异。
- 不宣称缺少 Secure 必然导致 HTTPS 登录失败，也不把 Host-only 当作待修缺陷。

## 5. 第二阶段：公共契约与前端可靠性

### T05：保留完整的前端错误契约

**依据与入口：** [公共请求层](../baosys-common-ui/src/request.ts)、[公共响应类型](../baosys-common-ui/src/api.ts)、[Manager 业务异常](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/error/GlobalExceptionHandler.java)。

**设计与修改：** `RequestError` 在保留 `message`、`status` 的基础上，增加可选 `code` 和 `traceId`。HTTP 错误及 HTTP 成功但业务失败的响应采用一致归一化方式；非统一协议响应、超时和网络错误也有明确结果。使用类型保护，不靠 `any` 或消息字符串判断业务类型。

认证内部仍可使用 Axios 状态判断刷新结果；业务边界统一抛 RequestError，不因重构破坏既有 401 恢复和一次重试规则。AccountChangedError、LoginExpiredError 等语义错误不被普通网络错误覆盖。请求层不弹窗，页面决定呈现；需要排障时可展示或复制 traceId，不引入新的遥测平台。

**验收：** 账户重名等真实业务错误能取得 code/status/traceId；超时、断网、非 JSON 错误不导致二次解析异常；一次失败只在一个 UI 边界提示；旧调用方仍能读取 message/status。

**交付记录（2026-11-29）：**

- [公共请求层](../baosys-common-ui/src/request.ts) 的 `RequestError` 新增只读可选 `code`、`traceId`，保留原 `message`、`status` 和两参数构造方式；可选第三参数 `{ code, traceId }` 复用现有 `ApiResponse` 字段类型。HTTP 失败与 HTTP 200 的业务失败统一读取元数据，后者保留实际 `status=200`，不再丢失状态。
- 响应体先按 `unknown` 检查，仅接受合法的非空字符串消息/业务码/追踪标识；HTML、空响应、无效 JSON 和异常字段类型不会引起二次解析异常，缺少 `data` 的成功信封会作为格式错误拒绝。网络失败、两种 Axios 超时码均有明确的 `RequestError` 提示；没有服务端元数据时不虚构业务码或 traceId。
- 认证内部通道保留 Axios HTTP 错误供刷新判断，登录/退出在原有业务边界转换。`AccountChangedError`、`LoginExpiredError` 和已有 `RequestError` 保持原实例；保留一次 401 恢复重试和页面负责提示的边界。后端已有完整错误响应，本次无需修改 Java 业务代码或响应契约。
- **完整浏览器回归 54 项通过，0 失败、0 跳过**：认证协调 11 项、生产导航 5 项、[请求错误契约](../baosys-manager-ui/tests/request-contract.spec.js) 18 项、页面与导航 20 项。除 HTTP/业务错误、超时与断网外，明确检查了语义错误类型不变、第二次 401 不再刷新，以及重名失败仅提示一次并保留编辑表单。入口为 UI 目录下 `node node_modules/@playwright/test/cli.js test`，使用 Edge。
- **真实 Nginx/TLS 回归 6 项通过，0 失败、0 跳过**：[隔离联调脚本](../scripts/tests/proxy.test.cjs) 保留 T03 的 5 项，并新增真实重名账户用例。在独立 PostgreSQL、真实 Service/Gateway 和浏览器中，以生产 API/请求模块调用创建接口，确认 `RequestError.code=USER_409_001`、`status=409`、message 和 traceId 与后端响应一致。测试入口单独构建到 `.run/proxy-tests/`，已检查不包含在正常 Web Jar 中；测试容器和进程已清理。
- 已执行 `npm ci --no-audit --no-fund`，安装副本与公共请求源文件哈希一致。`npm run build`（含类型检查和 Vite 生产构建）、相关文件 Prettier 检查及脚本语法检查通过；Maven 使用已构建前端产物完成 Service/Web 打包。本次打包使用 `-DskipTests -Dskip.frontend=true`，不将 T03 的历史后端测试记录算作本次重跑。日志位于 `.run/t05-ui-build.log`、`.run/t05-browser.log`、`.run/t05-package.log`、`.run/t05-proxy.log`。
- 稳定契约已同步到[公共 UI 文档](../baosys-common-ui/README.md#请求与错误契约)、[前端规范](frontend-conventions.md#错误提示)及中英文公共基础设施/开发文档。T04 按用户要求跳过，本次未实施 Cookie 属性改动；身份复核与异步页面状态不属于本项交付，见后续 T06 记录。修改保留在工作区，未部署、提交或推送。

### T06：完善身份复核与异步页面状态

**依据与入口：** [App 身份复核](../baosys-manager-ui/src/App.vue)、[认证 Store](../baosys-manager-ui/src/store/auth.ts)、[路由配置](../baosys-manager-ui/src/router/index.ts)、[受保护布局](../baosys-manager-ui/src/layouts/AdminLayout.vue)、[页面状态组件](../baosys-common-ui/src/components/PageState.vue)、[用户列表](../baosys-manager-ui/src/views/user/UserManagementView.vue)、[会话列表](../baosys-manager-ui/src/views/user/LoginManagementView.vue)。

**设计与修改：**

- 区分正在复核、已确认失效和暂时服务故障；不在每次 visibilitychange 时先清空所有身份信息再静默吞错。
- 用户快照、目录及请求版本协调更新。401 按现有恢复策略处理；403 不循环登录；网络/503 显示可恢复状态。
- 同主机跨端口可能已经换账户。复核未完成或失败时，旧身份快照最多用于稳定展示，不能继续启用受身份影响的写操作；确认新账户后清理旧账户数据与在途请求。
- 首次进入受保护页面失败时提供明确的错误与重试入口，不只 toast 后终止导航。复用 PageState，不另建状态框架。
- 用户列表、会话列表只接受当前筛选对应的最新请求结果；用简单请求序号或取消机制处理乱序，loading 和错误状态也遵循同一规则。
- 同步修正前端规范中“复核一律先清理再恢复”的约定，防止后续开发重新引入问题。

**验收：** 切回标签遇 503 后可重试恢复；确认失效后正确登录；跨账号时旧响应不写回；慢搜索 A 不覆盖后发搜索 B；离页请求不会污染新页面；现有同源跨标签刷新测试仍通过。

**交付记录（2026-11-30）：**

- [认证 Store](../baosys-manager-ui/src/store/auth.ts) 明确区分 `idle/checking/ready/error/expired`，只在 `ready` 时允许业务操作；`restoreSession(true)` 强制复核，并发调用共用请求。用户与目录作为单个内存快照发布，版本失效后旧恢复不能写回；失败时保留旧快照仅供展示，401 最多恢复重试一次，403/网络/503 提供可恢复状态。
- [受保护布局](../baosys-manager-ui/src/layouts/AdminLayout.vue) 统一承接身份恢复、路由权限检查与 `PageState` 重试。首次失败保留目标路由，权限变化后先阻止业务页挂载，再进入已授权系统页。复核期间卸载业务页及抽屉，确认后按当前身份重建，**未保存的编辑需重新开始**；旧快照不会继续启用写操作。
- [公共请求层](../baosys-common-ui/src/request.ts) 新增 `invalidate()`，覆盖等待 CSRF、迟到响应和 401 恢复前后。Manager 的 `recoverSession(sent, assertActive)` 在刷新发送前与返回后检查有效性，旧刷新不会发布版本、误报退出或重放写请求。CSRF 失败保留其独立请求的 HTTP/业务错误契约；失效不撤销服务端已经执行的操作。
- 目录类型与接口分别归入 [types/system.ts](../baosys-manager-ui/src/types/system.ts)、[api/system.ts](../baosys-manager-ui/src/api/system.ts)，目录 composable 只生成展示数据。两个列表复用 [useLatestRequest](../baosys-manager-ui/src/composables/useLatestRequest.ts)，用序号统一保护结果、错误及 loading，销毁时使旧请求失效；旧写操作完成后不再弹提示或加载新页面。
- 冷启动回归定位并修正了 Vite 首次发现 Arco 自动导入样式后整页重载的问题：[Vite 配置](../baosys-manager-ui/vite.config.mts) 显式预构建样式入口，不依靠暖缓存重跑。前端规范已移除“复核先清理再恢复”的旧约定，并同步 Manager README、公共 UI 及中英文基础设施/开发文档。
- **冷缓存完整浏览器回归 84 项通过，0 失败、0 跳过**：认证协调 18、生产导航 5、错误契约 20、[身份状态](../baosys-manager-ui/tests/session-state.spec.js) 13、[列表时序](../baosys-manager-ui/tests/list-request-order.spec.js) 8、页面与导航 20。覆盖首次错误重试、503/断网/403、确认失效、用户/目录一致发布、旧刷新及写操作、同源换号、跨端口 Cookie 变化和乱序/离页。跨端口用例使用真实浏览器 Cookie、隔离 localStorage 与显式 visibilitychange，API 为测试替身，不等同于跨端口刷新锁或完整第二子系统验收。日志：`.run/t06-browser.log`。
- **真实 Nginx/TLS 回归连续两轮各 6 项通过，均为 0 失败、0 跳过**：[联调脚本](../scripts/tests/proxy.test.cjs) 使用隔离 PostgreSQL、真实 Service/Web、Nginx TLS 与 Edge，验证代理头、Discovery/JWKS、共享登录/退出、异域 OAuth 授权码/刷新/UserInfo/OIDC 登出及真实重名错误契约。首次运行的 OAuth 登录页等待超时未在两轮重跑中复现，原因未确认；脚本现于失败时输出页面诊断并保存 `oauth-failure.zip`，未放宽断言、延长等待或启用自动重试。日志：`.run/t06-proxy.log`（首次）、`.run/t06-proxy-retry.log`、`.run/t06-proxy-final.log`。两轮测试容器和 Java 进程均已清理。
- `npm ci` 后公共请求源码与安装副本哈希一致；`npm run build`（类型检查与 Vite）、修改文件的 Prettier、脚本语法、117 个中英文键一致性及文档链接检查通过。Maven 以 `-DskipTests -Dskip.frontend=true` 使用本次前端产物完成 Service/Web 打包，Web Jar 入口与最新 `dist` 一致且不含测试 harness。本项未修改 Java 业务代码，未重跑 Java 单元测试；日志：`.run/t06-ui-build.log`、`.run/t06-package.log`。
- 本项交付时，T04 按用户要求跳过，T07～T10 尚未实施；修改保留在工作区，未部署、提交或推送。

### T07：新增稳定账户身份契约

**依据与入口：** [TokenIssuer](../baosys-common-security-core/src/main/java/baosys/common/security/jwt/TokenIssuer.java)、[JWT 常量](../baosys-common-security-core/src/main/java/baosys/common/security/jwt/JwtConstants.java)、[主体解析](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/security/AccountTokenSubjectResolver.java)、[当前用户响应](../baosys-manager/baosys-manager-api/src/main/java/baosys/manager/api/module/responses/CurrentUserResponse.java)。

**设计与修改：**

- 保留 Access JWT 的 `sub=登录记录 ID`，新增 `account_id=稳定账户 ID`。声明采用十进制字符串，避免跨语言消费时损失整数精度；不连带改动现有 HTTP DTO 的 ID 类型。
- 共享登录与 OAuth 令牌签发使用同一账户声明，取自已验证、当前事务中读取的账户；不能接受客户端提交的账户 ID 作为身份依据。
- 公共安全核心提供小而明确的读取/校验入口，供已验签的 Jwt 使用，不依赖 Manager 数据库或服务实现；MVC/WebFlux 不互相引用。
- 业务归属、创建人和审计使用稳定账户标识，会话管理仍使用登录记录标识。补一个实际业务消费示例。
- 明确旧令牌过渡：Manager 现有流程继续兼容；新增依赖 account_id 的接口遇缺失声明时要求刷新或重登，不把 sub 当作替代值。不得在一次无说明的升级中全局拒绝全部旧令牌。

**验收：** 同账户多设备、重登、刷新及不同授权流程的 account_id 相同，sub 可不同；不同账户身份不串用；非法/缺失声明行为明确；旧令牌刷新后能进入新增业务；现有权限、会话撤销与 OIDC ID Token 语义保持不变。

**T07 交付记录（2026-11-30）：已完成。**

- 共享签发器新增十进制字符串 `account_id`，来自 Manager 事务内锁定读取的账户；Access `sub` 继续表示登录记录。Core 新增 [`JwtAccountId.require(jwt)`](../baosys-common-security-core/src/main/java/baosys/common/security/jwt/JwtAccountId.java)，严格读取正 BIGINT 范围的字符串，缺失或非法时返回认证错误，不回退到 `sub`，不新增全局旧令牌拒绝规则。HTTP DTO 类型及 OIDC ID Token 语义保留。
- 补充[可执行业务归属示例](../baosys-manager/baosys-manager-service/src/test/java/baosys/example/AccountOwnedRecordController.java)及[身份集成测试](../baosys-manager/baosys-manager-service/src/test/java/baosys/manager/app/controllers/AccountIdentityIntegrationTest.java)：业务表独立保存账户归属，不读取 Manager 身份表；真实 PostgreSQL 验证跨设备、重登、刷新、OAuth、账户切换，以及旧格式签名令牌和授权元数据的刷新过渡。示例仅在测试中导入，已检查不进入生产 JAR；完整第二子系统仍由 T09 交付。
- **完整后端回归 203 项通过，0 失败、0 错误、0 跳过**：默认测试 141、PostgreSQL/Gateway 集成测试 62；已逐一核对本轮 54 份 Surefire/Failsafe XML 报告。执行 `mvn -B -o -pl baosys-manager/baosys-manager-service,baosys-manager-web -am verify -Pintegration-tests -Dskip.frontend=true`，显式加载本机 Mockito 5.17.0 agent，完成 Service/Web 打包。日志：`.run/t07-backend-final.log`；前端沿用 T06 产物，本项未变更前端源码。
- 首轮集成测试暴露的两类测试问题已修复：列表断言改为集合内容匹配，避免框架把响应转换为 `List.of` 的内部类型；原用户搜索用例改用共享登录建立单个会话，修正 OAuth 辅助流程会额外创建一个会话的测试准备错误。未放宽业务断言，修复后全量通过。首轮日志：`.run/t07-backend.log`。
- **真实 Nginx/TLS 回归 6 项通过，0 失败、0 跳过**：[联调脚本](../scripts/tests/proxy.test.cjs)使用本次 Service/Web JAR、隔离 PostgreSQL、Nginx TLS 与 Edge，新增共享登录/OAuth 的 `account_id` 一致性、刷新稳定性、不同登录 `sub` 与原 OIDC 语义断言；同时通过代理头、Discovery/JWKS、登录退出、UserInfo 和真实业务错误契约检查。日志：`.run/t07-proxy.log`，产物：`.run/proxy-tests/run-MpFW1Q/`。测试容器与 Java 进程已清理。
- 接入规则、升级顺序和自定义签发调用的显式账户参数要求已同步到[公共基础设施](shared-infrastructure.md#稳定账户身份)、[认证与会话](modules/manager/auth_and_session.md#3-jwt-契约)、依赖边界及对应英文文档。文档链接、脚本语法和差异空白检查通过。T04 继续跳过，T08～T10 待后续指令；修改保留在工作区。

### T08：统一目录与输入契约

**依据与入口：** [系统目录](../baosys-systems.yml)、[SystemCatalog](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/config/SystemCatalog.java)、[权限持久化](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/database/converter/PermissionPersistenceConverter.java)、[前端权限工具](../baosys-manager-ui/src/utils/permissions.ts)、[创建账号契约](../baosys-manager/baosys-manager-api/src/main/java/baosys/manager/api/module/payloads/UserCreateRequest.java)、[账号应用服务](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/services/impl/UserAppServiceImpl.java)。

这里处理输入与实现不一致，不扩大为权限模型重做或密码强度专项。

- 目录编码在启动时统一校验。系统编码采用明确规则，例如大写字母开头，后续允许大写字母、数字、下划线；前端按目录成员判断系统入口，不再用仅大写字母的正则自行推断。
- 权限码须归属于对应系统、分段非空，并禁止逗号等破坏现有持久化回读的字符。保留 `MGR:user:session:list` 等多段权限，不错误限定为固定三段。
- 非法配置应指出具体系统与字段；合法新系统如 CRM2 的授权不能在前端编辑保存时被当作下架权限删除。上线前核对外部目录，不静默重写已有权限码。
- 现有密码契约允许至 128 字符，而当前 BCrypt 实现限制 72 个 UTF-8 字节。保留最小长度规则，统一创建、改密及管理员初始化的字节上限与提示，前后端契约一致。不能静默截断密码，也不顺手切换密码算法；现有密码验证兼容性另行验证。

**验收：** CRM2 目录加载、授权、编辑、保存后权限保持；非法/重复/跨系统/逗号权限启动即报错；多段已有权限正常；密码 72/73 字节及多字节字符边界得到明确业务错误而非编码器内部异常。

**T08 交付记录（2026-12-01）：已完成。**

- **目录与编码契约统一**：[SystemCatalog](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/config/SystemCatalog.java) 启动时校验 `system-type` 匹配 `[A-Z][A-Z0-9_]*`（支持 `CRM2`、`ERP_V2` 等），每条权限码须以所属 `<system-type>:` 开头、冒号分段均非空且仅含 `[A-Za-z0-9._-]`（禁止逗号与空白，支持 `MGR:user:session:list` 等多段权限）并全局唯一，非法配置报错明确指出系统与字段；[PermissionSet](../baosys-common-security-core/src/main/java/baosys/common/security/resource/PermissionSet.java) 对齐 `[A-Z][A-Z0-9_]*`，[PermissionPersistenceConverter](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/database/converter/PermissionPersistenceConverter.java) 编码时防御性拒绝逗号或首尾空白。
- **前端目录驱动入口识别**：[permissions.ts](../baosys-manager-ui/src/utils/permissions.ts) 与 [useSystemCatalog.ts](../baosys-manager-ui/src/composables/useSystemCatalog.ts) 移除 `/^[A-Z]+$/` 硬编码正则，统一按当前目录成员判断系统入口与权限标签；[UserManagementView.vue](../baosys-manager-ui/src/views/user/UserManagementView.vue) 与 [LoginManagementView.vue](../baosys-manager-ui/src/views/user/LoginManagementView.vue) 传入目录 `systemTypes`，合法新系统如 `CRM2` 在编辑保存时不再被误判为下架权限。
- **密码 72 UTF-8 字节上限统一**：[UserCreateRequest](../baosys-manager/baosys-manager-api/src/main/java/baosys/manager/api/module/payloads/UserCreateRequest.java) 暴露 `MIN_PASSWORD_LENGTH = 8`、`MAX_PASSWORD_UTF8_BYTES = 72` 并移除冲突的 `max = 128` 注解；[UserAppServiceImpl](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/services/impl/UserAppServiceImpl.java) 在创建与更新路径共用 8 字符下限与 72 UTF-8 字节上限校验，违规统一返回业务错误 `USER_400_003`（不静默截断，不触及 BCrypt 内部异常）；[DefaultAdminInitializer](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/app/config/DefaultAdminInitializer.java) 保留至少 12 字符并增加 72 UTF-8 字节上限校验；前端表单使用 `TextEncoder` 校验字节上限并同步更新中英文文案（118 键完全一致）。真实 `BCryptPasswordEncoder` 单测确认 72 字节（含 24 个中文字符）正常编码与匹配，73 字节及多字节超限均由业务校验拦截，既有 `matches` 兼容不抛异常。
- **全量后端回归 205 项通过，0 失败、0 错误、0 跳过**：10 个 Maven 模块执行 `mvn -B -o verify -Pintegration-tests "-Dskip.frontend=true"`，Surefire 142 项 + Failsafe（真实 PostgreSQL 17 / Gateway 集成）63 项全部通过（54 份 XML 报告核对），含新增目录边界单测、真实 BCrypt 边界单测及 `UserControllerIntegrationTest` HTTP 密码字节边界集成用例；6 模块运行时依赖隔离检查全部 PASS。
- **完整浏览器回归 86 项通过，0 失败、0 跳过**：`npm.cmd --prefix baosys-manager-ui run test:browser`（Edge）通过，含新增 [catalog-and-input-contract.spec.js](../baosys-manager-ui/tests/catalog-and-input-contract.spec.js) 验证 `CRM2` 加载/展示/编辑保存与多段权限保持，以及新建/编辑表单 72/73 字节与多字节输入无截断拦截。`vue-tsc --noEmit && vite build`、修改文件 Prettier、中英文键一致性及 `baosys-manager-web` JAR 重打包均通过。
- 中英文 [权限模型](modules/manager/permission_model.md)、[Manager 模块设计](modules/manager/manager_module_design.md) 及 [baosys-systems.yml](../baosys-systems.yml) 注释已同步。验证边界：本次未运行真实 Nginx/TLS 端到端联调（`proxy.test.cjs`）；T04 继续跳过，下一步按确认顺序执行 **T08.5**。修改保留在工作区，未提交或推送。

### T08.5：OAuth 2.1 强制 PKCE 与网关双模式互斥

**依据与入口：** [BrowserOAuth2Configuration](../baosys-common-gateway/src/main/java/baosys/common/security/gateway/BrowserOAuth2Configuration.java)、[GatewaySecurityConfig](../baosys-common-gateway/src/main/java/baosys/common/security/gateway/GatewaySecurityConfig.java)、[ReactiveJwtDecoderConfiguration](../baosys-common-gateway/src/main/java/baosys/common/security/config/ReactiveJwtDecoderConfiguration.java)、[Manager Service 配置](../baosys-manager/baosys-manager-service/src/main/resources/application.yml)、[授权服务器配置](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/security/AuthorizationServerConfiguration.java)。

按用户确认的策略（方案 C）：外部接入系统同属统一业务体系，按需共享内部权限，暂不裁剪外部 OAuth 客户端 Access Token 的 `permissions` 声明；重点闭环 OAuth 2.1 授权码流程及网关可选开启模式。

- **两端强制 PKCE（S256）**：网关 `BrowserOAuth2Configuration` 为 `DefaultServerOAuth2AuthorizationRequestResolver` 启用 `OAuth2AuthorizationRequestCustomizers.withPkce()`；认证中心授权码客户端启用/强制 `require-proof-key: true`，理清内部 `baosys-web` 与外部 OAuth 客户端配置边界。
- **网关双模式互斥（仅影响开启 OAuth 2.1 模式的网关）**：内部子系统网关（`baosys.browser-oauth2.enabled=false`，默认）保持不变，继续支持显式 Bearer 头与 `BAOSYS_ACCESS_TOKEN` 共享 Cookie；当网关显式开启 `baosys.browser-oauth2.enabled=true` 时，资源服务器 `bearerTokenConverter` 仅读取显式 `Authorization` 头，不再回退读取 `BAOSYS_ACCESS_TOKEN` Cookie，浏览器请求完全交由该网关的 OAuth2 WebSession 与自动续期处理，避免同主机/同域下过期或异账号共享 Cookie 覆盖或打断 OAuth2 续期。
- **配置校验对齐**：`ReactiveJwtDecoderConfiguration` 补齐与 MVC `JwtDecoderConfiguration` 一致的 `audiences` 启动校验。

**验收：** 开启 `baosys.browser-oauth2.enabled=true` 的网关发起授权请求携带 `code_challenge`/`code_challenge_method=S256`；认证中心拒绝不带 PKCE 的授权码请求；开启 OAuth2 模式的网关存在过期或有效 `BAOSYS_ACCESS_TOKEN` Cookie 时不干扰自身 WebSession 认证与刷新；默认内部网关（`enabled=false`）的共享 Cookie 与显式 Bearer 行为保持不变。

**T08.5 交付记录（2026-12-01）：已完成（方案 C）。**

- **两端强制 OAuth 2.1 PKCE（S256）**：网关 [BrowserOAuth2Configuration](../baosys-common-gateway/src/main/java/baosys/common/security/gateway/BrowserOAuth2Configuration.java) 为 `DefaultServerOAuth2AuthorizationRequestResolver` 启用 `OAuth2AuthorizationRequestCustomizers.withPkce()`；认证中心 [application.yml](../baosys-manager/baosys-manager-service/src/main/resources/application.yml) 默认客户端切换 `require-proof-key: true`，[AuthorizationServerConfiguration](../baosys-manager/baosys-manager-service/src/main/java/baosys/manager/infra/security/AuthorizationServerConfiguration.java) 在 `OAuth2AuthorizationCodeRequestAuthenticationProvider` 组合校验器中全局要求 `code_challenge` 非空且 `code_challenge_method=S256`，防止新增外部客户端遗漏配置绕过 PKCE。按方案 C，保留外部客户端与内部一致的 `permissions` 声明契约，不做裁剪。
- **网关双模式严格互斥**：[GatewaySecurityConfig](../baosys-common-gateway/src/main/java/baosys/common/security/gateway/GatewaySecurityConfig.java) 在 `baosys.browser-oauth2.enabled=true` 时，资源服务器 `bearerTokenConverter` 仅读取显式 `Authorization` 头，不再回退读取 `BAOSYS_ACCESS_TOKEN` Cookie；默认内部网关（`enabled=false`）行为完全不变，继续支持显式 Bearer 与共享 Access Cookie。
- **配置校验对齐**：[ReactiveJwtDecoderConfiguration](../baosys-common-gateway/src/main/java/baosys/common/security/config/ReactiveJwtDecoderConfiguration.java) 补齐与 MVC `JwtDecoderConfiguration` 一致的 `audiences` 启动校验，非 `def` 配置在启动期即失败。
- **全量后端回归 207 项通过，0 失败、0 错误、0 跳过**：10 个 Maven 模块执行 `mvn -B -o verify -Pintegration-tests "-Dskip.frontend=true"`，Surefire 143 项 + Failsafe 64 项（55 份 XML 报告核对）全部通过。覆盖 `AuthorizationServerIntegrationTest` 拒绝无 PKCE 与 `plain` PKCE、`GatewaySecurityIntegrationTest` 验证 OAuth 2.1 跳转带 `code_challenge_method=S256` 及无效/有效共享 Cookie 均不干扰 WebSession 续期、新增 [GatewaySharedCookieCsrfIntegrationTest](../baosys-manager-web/src/test/java/baosys/managerweb/security/GatewaySharedCookieCsrfIntegrationTest.java) 验证默认内部网关共享 Cookie + CSRF，以及 `DecoderWiringTest` 验证非法 `audiences` 启动失败。
- **真实 Nginx/TLS 端到端回归 6 项通过，0 失败、0 跳过**：使用本次新打包的 Service/Web JAR 执行 `node --test scripts/tests/proxy.test.cjs`（产物目录 `.run/proxy-tests/run-Yo6C5B`），全部 6 项通过，测试容器与 Java 进程已清理。
- 中英文 [认证与会话](modules/manager/auth_and_session.md) 文档已同步。本项未改动前端源码；T04 继续跳过，下一步按计划推进 **T09**。修改保留在工作区，未提交或推送。

## 6. 第三阶段：证明可扩展、可重复交付

### T09：交付一个真实的最小第二子系统

**目标：** 新开发者复制一个小样例即可接入，不必从 Manager 中删出一个新业务系统。

**范围与设计：**

- 建议放在 `examples/notes/`，系统编码为 DEMO；该目录是拟新增位置。通过显式示例构建/启动入口启用，不进入默认生产目录或默认 Manager 启动组。
- 只实现一个便笺列表与新增操作、一张业务表、入口权限及两项操作权限，使用自己的 API 契约、Service、Web 静态宿主和 UI。
- 业务表使用稳定 account_id 记录创建人；同账户重新登录仍能识别原有数据。仅演示该业务的归属规则，不提取通用数据权限框架。
- 复用公共布局、请求、错误、身份读取及授权能力，不复制 Manager 登录、刷新和退出实现。认证请求与业务请求使用各自所属网关的 CSRF 规则。
- 用真实第二个网关和服务验证依赖边界；独立 schema/迁移，不读取 Manager 业务表，不依赖 manager-service JAR。
- 提供一条完整本地启动路径，包含隔离 PostgreSQL、Manager、样例和 Nginx。生产等价验收使用同一 Origin 的不同路径；不同端口开发模式只声明其实际支持范围。
- 在公共 UI 源码修改后重新安装本地包，防止测试仍消费 node_modules 中的旧副本。只有样例暴露出真实重复时才继续提取公共代码。

**验收：**

- 未登录访问 DEMO → Manager 登录 → 原页面；无 MGR 权限但有 DEMO 权限的用户可以使用示例业务。
- 缺少业务操作权限时界面与接口一致；普通业务能保留错误码和 traceId。
- 同源多标签下并发刷新、切换账户、退出及重新登录正常；不同网关 CSRF Cookie 不相互覆盖，认证恢复用对端点。
- 浏览器 → Nginx → 两个 Gateway → 对应 Service → PostgreSQL 的链路真实运行；不得用 mock API 或假第二页面代替验收。
- 不承诺跨端口共享 Web Locks/localStorage，不新增跨端口协调桥来掩盖部署约定。

**T09 交付记录（2026-12-01）：已完成。**

- **最小第二子系统 `examples/notes/`（系统编码 `DEMO`）**：通过根 [pom.xml](../pom.xml) 的显式可选 profile `-Pexamples` 启用，不进入默认构建、默认 `baosys-systems.yml` 目录或默认 Manager 启动组。包含独立契约 [notes-api](../examples/notes/notes-api/pom.xml)、资源服务 [notes-service](../examples/notes/notes-service/pom.xml)（独立 PostgreSQL schema `notes` 与表 `demo_note`，复用 `@EnableUltraViresCheck`、`JwtAccountId.require(jwt)` 及 `ApiExceptionHandler`，实现 `DEMO:note:list` / `DEMO:note:create` 与业务冲突码 `NOTE_409_001`）、独立网关 [notes-web](../examples/notes/notes-web/pom.xml)（`@EnableAuthenticationCheck`、`DEMO` 入口规则、独立 CSRF 端点 `/api/baosys-notes/csrf` 与独立 Cookie `BAOSYS-NOTES-XSRF-TOKEN`）以及最小前端 [notes-ui](../examples/notes/notes-ui/package.json)（复用 `@baosys/common-ui` 布局、请求/错误契约、跨标签认证协调与已授权系统页，登录与登出直接跳转 Manager，不复制认证实现）。
- **公共请求层多网关 CSRF 完善**：实际接入暴露出非 Manager 子系统的业务写请求与 `/browser-auth/refresh` 分属两个网关，[request.ts](../baosys-common-ui/src/request.ts) 新增可选 `authCsrfPath`（默认回退 `csrfPath`）并按端点缓存 CSRF 请求，已同步更新 [common-ui README](../baosys-common-ui/README.md) 并重新安装至 `baosys-manager-ui` 与 `examples/notes/notes-ui`（三处 `request.ts` SHA-256 哈希一致）。
- **本地启动与生产等价拓扑**：提供 [示例目录](../examples/notes/baosys-systems-demo.yml)、[双系统 Nginx 路由模板](../examples/notes/nginx-dual-system.conf) 及 [接入说明](../examples/notes/README.md)，明确区分同源按路径部署与本地多端口开发的实际支持边界（不承诺跨端口共享 Web Locks/localStorage）。
- **后端构建、集成与依赖隔离验证**：`mvn -B -o "-Pexamples,integration-tests" -pl examples/notes/notes-service,examples/notes/notes-web -am verify "-Dskip.frontend=true"` 通过（整个 Reactor 仅 9 模块，不含任何 Manager 模块），`NotesDependencyIsolationTest`、`NotesWebDependencyIsolationTest` 与真实 PostgreSQL 17 `NotesIntegrationTest` 全通过；`notes-api` / `notes-service` / `notes-web` 运行时依赖树隔离检查全部 `PASS`（零 Manager 依赖、MVC 与 WebFlux 严格隔离）。
- **真实双系统端到端回归 4 项全通过，0 失败、0 跳过**：[dual-system.test.cjs](../scripts/tests/dual-system.test.cjs) 使用真实打包的 Manager Service + Manager Web + Notes Service + Notes Web（双网关均开启 `CSRF_ENABLED=true`）+ PostgreSQL 17 + Nginx 1.28 TLS + Edge，验证：未登录访问 `DEMO` → Manager 登录 → 无 `MGR` 权限返回 `DEMO`；创建便笺并写入独立 `notes.demo_note`（`owner_account_id` 为稳定 `account_id`）；重复标题在界面保留 `NOTE_409_001` 与非空 `traceId`；重登换新 `sub` 仍识别原数据；缺少 `DEMO:note:create` 时界面隐藏创建且接口返回 403、访问 Manager API 返回 403；同源多标签下双网关 CSRF Cookie（`BAOSYS-MGR-XSRF-TOKEN` / `BAOSYS-NOTES-XSRF-TOKEN`）共存不覆盖、并发 401 仅触发一次 `/browser-auth/refresh`（使用 Manager CSRF）、换号隔离数据以及统一跳转 `/baosys-manager/#/sign-out` 登出后双侧接口均返回 401。产物目录 `.run/dual-system-tests/run-DfNViL`，容器与进程已清理。
- **前端与回归验证**：`notes-ui` 与 `manager-ui` 的 `vue-tsc --noEmit && vite build` 均通过；重新安装 `@baosys/common-ui` 后，`baosys-manager-ui` 完整 Playwright 回归 **86 项全部通过**（0 失败、0 跳过）。T04 继续跳过，下一步按计划推进 **T10**。修改保留在工作区，未提交或推送。

### T10：建立持续验证并校准工具链、文档

**依据与入口：** [根 POM](../pom.xml)、[Manager UI 清单](../baosys-manager-ui/package.json)、[前端锁文件](../baosys-manager-ui/package-lock.json)、[Playwright 配置](../baosys-manager-ui/playwright.config.js)、[依赖隔离脚本](../scripts/check-dependency-isolation.ps1)、[启动文档](development.md)、[公共基础设施](shared-infrastructure.md)。

**设计与修改：**

- 将已有单元、数据库集成、浏览器、依赖隔离和新增部署烟测接入 CI。若仓外已有流水线则复用；GitHub 主仓默认采用仓内 workflow，保持脚本可本地运行。
- 对齐 Node 要求：当前锁定的 vue-i18n 要求 Node 22，而应用 engines/文档仍允许 20.19。确定一个兼容的固定工具链版本，统一 Maven、CI、前端声明和文档，不顺手升级全套依赖。
- 保留 `npm ci` 和锁文件；CI 显式安装并选择浏览器，不依赖个人电脑已有 Edge。Mockito 如需 agent，由构建可移植配置提供，不写本机绝对缓存路径。
- 按成本组织检查：PR 运行单元、类型/构建、依赖边界及必要集成测试；完整双系统 HTTPS 烟测至少是发布前必过项，且能手动复现。
- 部署烟测使用隔离数据库、临时测试域名/证书和真实打包产物；清楚区分模拟浏览器用例与完整链路用例。
- 修改对应中英文主题文档，不再复制一套长期维护的部署说明。校准“Manager URL 自动推导”、代理头、Cookie、OAuth 路径和测试范围等描述。
- 核实并删除不存在的测试承诺，例如当前文档提到但仓内未找到的 StorageJsonCompatibilityTest；仅在实际消费需求成立时补测试，不能为凑文档建立虚假业务样本。
- 核对日志等近期实现与文档差异，以当前代码和用户选择为准；不根据旧评估恢复已被用户调整的策略。

**验收：** 从干净检出按文档可构建、测试和启动；CI 真正运行相应测试，不以默认排除集成测试的 `mvn test` 代替全部验证；前后端及双系统产物来自同一可追踪版本；所有链接、配置名和命令可用。

**T10 交付记录（2026-12-01）：已完成。**

- **统一工具链与可移植测试配置**：
  - Node 版本统一对齐为 **22.4.0+**（与根 [pom.xml](../pom.xml) 的 `v22.4.0` / npm `10.8.1`、锁定的 `vue-i18n` 及 `examples/notes/notes-ui` 一致）：[baosys-manager-ui/package.json](../baosys-manager-ui/package.json) 的 `engines.node` 更新为 `>=22.4.0`，并通过 `npm install --package-lock-only --offline` 同步 [baosys-manager-ui/package-lock.json](../baosys-manager-ui/package-lock.json) 根包声明，未升级任何第三方依赖。
  - Mockito 可移植 agent：根 [pom.xml](../pom.xml) 通过 `pluginManagement` 统一管理 `maven-dependency-plugin:properties`（`initialize` 阶段）与 Surefire/Failsafe `<argLine>@{argLine} ${baosys.test.argLine}</argLine>`；实际使用 Mockito 的 4 个模块（[baosys-common-gateway](../baosys-common-gateway/pom.xml)、[baosys-common-resource](../baosys-common-resource/pom.xml)、[baosys-manager-service](../baosys-manager/baosys-manager-service/pom.xml)、[baosys-manager-web](../baosys-manager-web/pom.xml)）显式启用并绑定 `"-javaagent:${net.bytebuddy:byte-buddy-agent:jar}"`，无本机绝对缓存路径，且不影响无 Mockito 的纯 API/核心模块。
  - Playwright 浏览器选择：[playwright.config.js](../baosys-manager-ui/playwright.config.js)、[proxy.test.cjs](../scripts/tests/proxy.test.cjs) 与 [dual-system.test.cjs](../scripts/tests/dual-system.test.cjs) 均改为 `PLAYWRIGHT_CHANNEL || (CI ? 'chromium' : 'msedge')`，本地保持 Edge，CI 显式安装并选用 Playwright Chromium。
- **跨平台依赖隔离与分层 CI 工作流**：
  - 新增跨平台脚本 [check-dependency-isolation.cjs](../scripts/check-dependency-isolation.cjs)（支持 `--examples` 检查核心 6 模块 + `examples/notes` 3 模块，支持 `--offline`）；保留 [check-dependency-isolation.ps1](../scripts/check-dependency-isolation.ps1) 并改为委托调用 `.cjs`，消除双份漂移。
  - 新增仓内 GitHub Actions 流水线 [ci.yml](../.github/workflows/ci.yml)（固定 Temurin JDK 17、Node `22.4.0`、Playwright Chromium），按成本分 3 个 Job：`backend-and-isolation`（PR 必跑核心与 `examples/notes` 的单元 + PostgreSQL/Gateway 集成测试、`check-dependency-isolation.cjs --examples`、`lifecycle.test.cjs`）、`frontend-and-browser`（PR 必跑双前端 `npm ci` + `npm run build`、`@baosys/common-ui` 源码同步检查、Playwright 模拟 API 浏览器回归）以及 `e2e-https-smoke`（`main` push / tag / `workflow_dispatch` / `run-e2e` 标签 PR 必跑完整含前端打包 `mvn -B -Pexamples verify -DskipTests` 与真实 Nginx TLS 单/双系统 E2E 烟测 `proxy.test.cjs` + `dual-system.test.cjs`）。
- **中英文主题文档全面校准**：
  - 成对更新 [development.md](development.md) / [development.en.md](development.en.md)、[shared-infrastructure.md](shared-infrastructure.md) / [shared-infrastructure.en.md](shared-infrastructure.en.md)、[environment-variables.md](environment-variables.md) / [environment-variables.en.md](environment-variables.en.md)、[dependency-boundaries.md](architecture/dependency-boundaries.md) / [dependency-boundaries.en.md](architecture/dependency-boundaries.en.md) 及根目录 [README.md](../README.md) / [README.en.md](../README.en.md)。
  - 已删除不存在的 `StorageJsonCompatibilityTest` 虚假测试承诺与已退役的 `baosys-common-password` 过期表述；同步 Node `22.4+`、OAuth 2.1 强制 PKCE S256 与网关双模式互斥、`authCsrfPath`、`examples/notes/` 与双系统真实链路验证入口、CI 分层结构，并清晰区分模拟 API 浏览器测试与真实打包链路烟测。
- **本地验证结果与边界**：
  - 核心 10 模块：`mvn -B -o verify -Pintegration-tests "-Dskip.frontend=true"` 全部通过（Surefire 143 + Failsafe 64 = **207 项通过**，0 失败、0 错误、0 跳过；55 份 XML 报告核对），验证可移植 `byte-buddy-agent` 在有/无 Mockito 模块均正常。
  - 示例后端 9 模块：`mvn -B -o "-Pexamples,integration-tests" -pl examples/notes/notes-service,examples/notes/notes-web -am verify "-Dskip.frontend=true"` 全部通过（含真实 PostgreSQL 17 `NotesIntegrationTest` 与依赖隔离单测）。
  - 跨平台与 PowerShell 依赖隔离检查：`node scripts/check-dependency-isolation.cjs --examples --offline` 与 `check-dependency-isolation.ps1 --examples --offline` 全部 **9 模块 `PASS`**。
  - 构建/启动生命周期回归：`node --test scripts/tests/lifecycle.test.cjs` **6 项通过**（0 失败、0 跳过）。
  - 前端构建与模拟 API 浏览器回归：`baosys-manager-ui` 与 `examples/notes/notes-ui` 的 `vue-tsc --noEmit && vite build` 均通过；`npm --prefix baosys-manager-ui run test:browser` **86 项全通过**（0 失败、0 跳过）。
  - 静态校验：`.github/workflows/ci.yml` 通过 SnakeYAML 2.4 完整解析校验；全仓 35 份 Markdown 文档相对链接与标题锚点校验 0 断链；全仓 `StorageJsonCompatibilityTest` 与 `20.19` 残留清零；`git diff --check` 无空白异常。
  - **如实注明验证边界**：`.github/workflows/ci.yml` 已在本地完成 YAML 语法校验且对应核心命令均在本地复现通过，但尚未推送至 GitHub 远端在云端 `ubuntu-latest` runner 上实际触发运行；同时历史残留空文件 `baosys-manager/package-lock.json`（已被历史提交追踪）未擅自删除，T04 继续保持跳过。修改保留在工作区，未提交或推送。

## 7. 后续按需项目

以下不自动计入 T01～T10 的完成条件，出现对应需求或数据变更时再单独实施：

| 项目 | 触发条件与建议 |
| --- | --- |
| 多管理员旧表单覆盖 | 当前行锁能串行执行写入，但不能识别旧表单。存在多人并发编辑需求时，增加 revision/乐观锁和明确 409 冲突提示；用两个旧快照验证，不仅测试两个数据库事务 |
| 数据库升级验证 | 第一项真实 schema 变更时补“旧库 + 旧数据 → 新迁移”测试。修正硬编码只允许 V1 的测试断言；已执行迁移不改校验和，不以删库替代升级 |
| 授权记录查询性能 | 有规模数据和 EXPLAIN/负载证据后再决定索引或存储调整；先确认清理调度，不把潜在扫描成本表述为已发生性能故障 |
| 公共包独立发版 | 确有分仓、错峰升级时，制定包版本、兼容性和升级测试；当前同仓源码包方式可以保留 |
| 更完整的业务权限模型 | 角色、组织、租户和通用数据权限由实际业务提出，单独设计，避免挤入本轮修复 |

## 8. 验证与完成规则

### 8.1 验证矩阵

| 变化范围 | 至少验证 |
| --- | --- |
| 构建/启动 | 运行文件保留、全量产物、两平台脚本、失败退出 |
| 跳转/状态/请求 | 类型构建、Hash 往返、错误元数据、503 恢复、乱序响应、跨账号旧请求 |
| JWT/账号契约 | 签发与读取、两条授权流程、旧令牌过渡、权限与会话生命周期 |
| Cookie/代理/协议路由 | 无端口 Cookie 行为测试、真实 TLS 终止与 HTTP 回源、discovery、授权码及客户端回调 |
| 公共模块 | MVC/WebFlux 类路径隔离、自动配置退让、Manager 与示例同时消费 |
| 数据库/迁移 | Testcontainers PostgreSQL 事务与生命周期；有迁移时验证旧数据升级 |

### 8.2 命令与环境边界

T01 已移除普通构建清空运行文件的副作用，使用正常构建流程，无需 `maven.antrun.skip`。构建/启动生命周期回归使用隔离目录，不连接业务数据库。完整本地与 CI 验证入口如下：

```powershell
node --test scripts/tests/lifecycle.test.cjs
mvn verify -Pintegration-tests
mvn -Pexamples,integration-tests -pl examples/notes/notes-service,examples/notes/notes-web -am verify "-Dskip.frontend=true"
node scripts/check-dependency-isolation.cjs --examples
npm --prefix baosys-manager-ui ci
npm --prefix baosys-manager-ui run build
npm --prefix baosys-manager-ui run test:browser
npm --prefix examples/notes/notes-ui ci
npm --prefix examples/notes/notes-ui run build
node --test scripts/tests/proxy.test.cjs
node --test scripts/tests/dual-system.test.cjs
git diff --check
```

涉及依赖调整再运行 `mvn dependency:analyze "-Dskip.frontend=true"` 并人工解释结果。格式检查按变更范围执行，不顺手改写无关文件。完整发布构建不能跳过前端。生成与测试输出放在既有忽略目录，禁止手改锁文件或自动生成声明。

若 Docker、端口、浏览器或权限不可用，完成不受影响的工作，记录未执行项和原因；不能把删测试、跳过断言或仅通过编译作为功能验收通过。此前的 121 项筛选测试结果不得在新改动后继续当作当前结果引用。

### 8.3 每个任务的完成条件

- 问题可通过明确场景验证，新增回归在修复后通过，相关已有行为未退化。
- 修改位置符合模块职责，无重复真相来源、无无用抽象和无说明的契约破坏。
- 配置/兼容/数据影响写入对应主题文档；测试结果注明范围与限制。
- 更新第 3 节任务状态，并在交付记录中保留提交或 diff 范围、验证结果及尚存事项。
- 仅修改该任务必要文件；不覆盖用户改动，不擅自部署、发布或操作现有业务数据库。

建议后续每次请求采用以下形式，任务编号可替换：

> 按 docs/baosys-evolution-plan.md 执行 T01。先核对当前实现，按文档的代码品味和验收条件完成修改、验证与状态更新。若关联问题已经修复，说明依据并跳过重复修改。

## 9. 参考依据

- [开发约定](conventions.md)、[前端公共规范](frontend-conventions.md)、[模块与依赖边界](architecture/dependency-boundaries.md)。
- [Spring Boot：反向代理与 Forwarded Headers](https://docs.spring.io/spring-boot/3.5/how-to/webserver.html#howto.webserver.use-behind-a-proxy-server)。
- [Nginx：proxy_pass 路径替换语义](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_pass)。
- [OpenID Connect Discovery：带路径 issuer 的配置端点](https://openid.net/specs/openid-connect-discovery-1_0.html#ProviderConfigurationRequest)。
- [RFC 8414：授权服务器元数据地址](https://www.rfc-editor.org/rfc/rfc8414.html#section-3.1)。

依赖默认行为以执行时仓库锁定版本为准。本文保留已经核实的行为边界，不将《问题.md》的原始措辞或历史聊天结论直接当作当前实现证据。
