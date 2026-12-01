# BaoSys 第二子系统最小示例（Notes / `DEMO`）

本示例演示如何在不复制 Manager 登录/登出逻辑、不依赖 `baosys-manager-service` JAR、不读取 Manager 数据库表的前提下，独立接入一个完整业务子系统。新增子系统的完整规则、改动清单与验收标准见 [新子系统接入规范](../../docs/subsystem-integration-guide.md)。

## 模块结构

| 目录 | 职责 |
| --- | --- |
| `notes-api/` | 业务接口契约与 DTO，仅依赖 `baosys-common-api` |
| `notes-service/` | Servlet 资源服务（`@EnableUltraViresCheck`），独立 PostgreSQL schema `notes` 与表 `demo_note`，按稳定 `JwtAccountId.require(jwt)` 隔离归属，声明 `DEMO:note:list` / `DEMO:note:create` 与业务错误 `NOTE_409_001` |
| `notes-web/` | WebFlux 网关与 SPA 托管（`@EnableAuthenticationCheck`），入口规则要求 `DEMO` 权限，使用独立 CSRF 端点 `/api/baosys-notes/csrf` 与独立 Cookie `BAOSYS-NOTES-XSRF-TOKEN` |
| `notes-ui/` | Vue 3 + TypeScript SPA，复用 `@baosys/common-ui`（布局、请求/错误契约、跨标签认证协调、已授权系统页）；业务写请求使用 `/api/baosys-notes/csrf`，刷新令牌使用 `authCsrfPath: '/api/baosys-manager/csrf'` |

## 构建与隔离约定

示例默认**不进入**仓库默认构建与默认 Manager 启动组，须显式启用 `-Pexamples`：

```powershell
# 1. 构建前端并全量打包（含 Manager 与 Notes 示例）
mvn -Pexamples verify

# 仅重跑示例后端（复用已有前端 dist）
mvn -Pexamples -pl examples/notes/notes-service,examples/notes/notes-web -am verify -Pintegration-tests "-Dskip.frontend=true"
```

## 本地启动路径

### 1. 同源按路径部署（推荐，与生产拓扑一致）

使用 [nginx-dual-system.conf](nginx-dual-system.conf) 将 Manager 与 Notes 挂载到同一 Origin（如 `https://app.baosys.test`）：

- Manager 启动时通过 `BAOSYS_SYSTEMS_CONFIG=file:./examples/notes/baosys-systems-demo.yml` 加载含 `DEMO` 的扩展目录；
- `BASE_URL=https://app.baosys.test`、`MANAGER_UI_URL_SUFFIX=/baosys-manager/`、`NOTES_UI_URL_SUFFIX=/baosys-notes/`；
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

打包后可直接运行隔离的真实双网关 + 双服务 + PostgreSQL 17 + Nginx + Edge 回归（自动清理容器与进程）：

```powershell
node --test scripts/tests/dual-system.test.cjs
```
