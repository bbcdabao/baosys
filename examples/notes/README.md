# BaoSys 第二子系统最小示例（Notes / `DEMO`）

本示例演示如何在不复制 Manager 登录/登出逻辑、不依赖 `baosys-manager-service` JAR、不读取 Manager 数据库表的前提下，独立接入一个完整业务子系统。新增子系统的完整规则、改动清单与验收标准见 [新子系统接入规范](../../docs/subsystem-integration-guide.md)。

## 目录结构（与 `baosys-manager` 同构）

本示例采用与仓库根目录 `baosys-manager` 完全一致的三目录布局，便于直接复制到根目录改名开发新子系统：

```text
examples/notes/
├── baosys-notes/               # 对应 baosys-manager/（仅聚合后端）
│   ├── pom.xml
│   ├── baosys-notes-api/       # 业务接口契约与 DTO，仅依赖 baosys-common-api
│   └── baosys-notes-service/   # Servlet 资源服务（@EnableResourceSecurity）
├── baosys-notes-web/           # 对应 baosys-manager-web/（可选，若前端由 Nginx 托管可省略）
└── baosys-notes-ui/            # 对应 baosys-manager-ui/（独立 Vue 3 + TypeScript SPA）
```

| 目录 | 职责 |
| --- | --- |
| `baosys-notes/baosys-notes-api/` | 业务接口契约与 DTO（`module/contract`、`module/payloads`、`module/responses`），仅依赖 `baosys-common-api` |
| `baosys-notes/baosys-notes-service/` | Servlet 资源服务（`@EnableResourceSecurity`），独立 PostgreSQL schema `notes` 与表 `demo_note`，按稳定 `JwtAccountId.require(jwt)` 隔离归属，声明 `DEMO:note:list` / `DEMO:note:create` 与业务错误 `NOTE_409_001` |
| `baosys-notes-web/` | WebFlux 网关与 SPA 托管（`@EnableGatewaySecurity`），入口规则要求 `DEMO` 权限，使用独立 CSRF 端点 `/api/baosys-notes/csrf` 与独立 Cookie `BAOSYS-NOTES-XSRF-TOKEN`；若使用外部 Nginx 直接托管前端静态产物与代理 API，该模块可选 |
| `baosys-notes-ui/` | Vue 3 + TypeScript SPA，复用 `@baosys/common-ui`（布局、请求/错误契约、跨标签认证协调、已授权系统页）；业务写请求使用 `/api/baosys-notes/csrf`，刷新令牌使用 `authCsrfPath: '/api/baosys-manager/csrf'` |

### 复制到根目录开发新子系统

1. 将 `baosys-notes/`、`baosys-notes-web/`（可选）、`baosys-notes-ui/` 三个平级目录复制到仓库根目录（与 `baosys-manager`、`baosys-manager-web`、`baosys-manager-ui` 同级），按新业务名 `<slug>` 重命名；
2. 调整相对路径层级（从 `examples/notes/` 移至根目录减少两级）：
   - `baosys-<slug>/pom.xml` 与 `baosys-<slug>-web/pom.xml` 的 `<relativePath>` 改为 `../pom.xml`；
   - `baosys-<slug>/baosys-<slug>-api/pom.xml` 与 `baosys-<slug>-service/pom.xml` 的 `<relativePath>` 改为 `../../pom.xml`；
   - `baosys-<slug>-ui/package.json` 的 `"@baosys/common-ui"` 改为 `"file:../baosys-common-ui"`；
3. 在根 `pom.xml`、根目录 [baosys-systems.yml](../../baosys-systems.yml) 及 Nginx 路由配置中按增量登记新子系统即可（详见 [新子系统接入规范](../../docs/subsystem-integration-guide.md)）。

## 构建与隔离约定

示例默认**不进入**仓库默认构建与默认 Manager 启动组，须显式启用 `-Pexamples`：

```powershell
# 1. 构建前端并全量打包（含 Manager 与 Notes 示例）
mvn -Pexamples verify

# 仅重跑示例后端（复用已有前端 dist）
mvn -Pexamples,integration-tests -pl examples/notes/baosys-notes/baosys-notes-service,examples/notes/baosys-notes-web -am verify "-Dskip.frontend=true"
```

## 本地启动路径

### 1. 同源按路径部署（推荐，与生产拓扑一致）

直接在根目录 [baosys-systems.yml](../../baosys-systems.yml)（或通过外部 `BAOSYS_SYSTEMS_CONFIG`）增量追加 `DEMO` 条目：

```yaml
    - system-type: DEMO
      ui-base-url: "${baosys.ui-base-url-pre}${NOTES_UI_URL_SUFFIX:8081/baosys-notes/}"
      home-path: /
      name: { zh-CN: 便笺示例, en-US: Notes Demo }
      permissions:
        - code: DEMO:note:list
          name: { zh-CN: 查看便笺, en-US: View notes }
        - code: DEMO:note:create
          name: { zh-CN: 新建便笺, en-US: Create notes }
```

在现有 Nginx 路由配置（见 [docs/nginx-path-routing.conf](../../docs/nginx-path-routing.conf)）中增量追加 `/api/baosys-notes/`、`= /baosys-notes`（308）与 `/baosys-notes/` 三条 `location` 后，挂载到同一 Origin（如 `https://app.baosys.test`）：

- 配置 `BASE_URL=https://app.baosys.test`、`MANAGER_UI_URL_SUFFIX=/baosys-manager/`、`NOTES_UI_URL_SUFFIX=/baosys-notes/`；
- 同时启动 4 个应用（可显式传入启动脚本）：

```powershell
./startup.bat baosys-manager.jar baosys-manager-web.jar baosys-notes.jar baosys-notes-web.jar
```

在该同源路径部署下，多标签页共享 `localStorage` 与 Web Locks（并发刷新单飞、切号即时通知与登出同步全部生效），且两个网关的 CSRF Cookie 互不覆盖。

### 2. 本地多端口直连开发（有限支持）

如本地直接分别访问 `http://localhost:8080/baosys-manager/` 与 `http://localhost:8081/baosys-notes/`：

- Host-only Cookie 可在 `localhost` 不同端口间共享，登录回跳与业务调用仍可工作；
- **不支持跨端口共享 `localStorage` / Web Locks**：不同端口下切号或退出不会自动广播到另一端口的标签页（依赖切回标签时的 `visibilitychange` 复核），不提供跨端口协调桥。

## 一键真实双系统端到端验收

打包后可直接运行隔离的真实双网关 + 双服务 + PostgreSQL 17 + Nginx + 浏览器回归（脚本会基于根目录 `baosys-systems.yml` 与 `docs/nginx-path-routing.conf` 在运行期动态拼接 `DEMO` 配置，并在结束后自动清理容器与进程）：

```powershell
node --test scripts/tests/dual-system.test.cjs
```
