# BaoSys 本地开发与部署端口总览

本文是 BaoSys 全平台端口规划与本地调试端口的**唯一参考清单**。其他文档（启动指南、AI 文档、环境变量说明等）均统一引用本页，新增子系统或调整端口时请优先更新本文。

---

## 端口分段规划原则

| 端口段 | 归属类别 | 说明 |
| :---: | :--- | :--- |
| **`808x`** | WebFlux 网关与 SPA 宿主（`*-web`） | 面向浏览器或 Nginx 上游的统一入口，按子系统顺序分配（`8080` / `8081` / `8082` ...） |
| **`909x`** | Java 业务资源服务（`*-service`） | 仅接受网关转发或内部校验，与 `808x` 一一对应（`9090` / `9091` / `9092` / `9093` ...） |
| **`517x`** | 前端 Vite 开发热重载（`*-ui`） | 仅 `npm run dev` 本地热更新时使用（`5173` / `5174` / `5175` ...） |
| **`5050`** | Python AI 执行面（本地开发） | 本地 `startup.bat` / `startup.sh` 拉起 `baosys-ai-runtime` 专用，避开 Java `909x` 段 |

---

## 1. 本地一键启动（`.\startup.bat` / `./startup.sh`）核心端口

执行 `mvn verify -DskipTests` 后运行根目录 `.\startup.bat`（Windows）或 `bash startup.sh`（Linux / macOS），会自动拉起以下 5 个核心服务：

| 端口 | 服务 / 模块 | 本地访问地址 / 健康检查 | 配置来源与覆盖环境变量 |
| :---: | :--- | :--- | :--- |
| **`8080`** | `baosys-manager-web` | `http://localhost:8080/baosys-manager/` | `GATEWAY_PORT` |
| **`9090`** | `baosys-manager-service` | `http://localhost:9090/baosys-manager/actuator/health` | `MANAGER_PORT` |
| **`8082`** | `baosys-ai-web` | `http://localhost:8082/baosys-ai/` | `AI_GATEWAY_PORT` |
| **`9092`** | `baosys-ai-service` | `http://localhost:9092/baosys-ai/actuator/health` | `AI_PORT` |
| **`5050`** | `baosys-ai-runtime` | `http://127.0.0.1:5050/health`（本地 Docker 映射 `127.0.0.1:5050->9093`） | `AI_RUNTIME_PORT` / `AI_RUNTIME_BASE_URL` |

> **说明**：`baosys-ai-service` 代码内默认基址与生产容器内网保持 `9093`；通过 `startup.bat` / `startup.sh` 本地一键拉起时，脚本会自动设置 `AI_RUNTIME_PORT=5050` 与 `AI_RUNTIME_BASE_URL=http://127.0.0.1:5050` 并注入给 `baosys-ai.jar`。

---

## 2. 前端开发热重载端口（Vite Dev Server）

仅在单独运行 `npm --prefix <ui-module> run dev` 进行前后端分离热更新调试时占用：

| 端口 | 前端模块 | 本地开发地址 | 代理目标网关 |
| :---: | :--- | :--- | :---: |
| **`5173`** | `baosys-manager-ui` | `http://localhost:5173/baosys-manager/` | `8080`（及 `/api/baosys-ai` → `8082`） |
| **`5175`** | `baosys-ai-ui` | `http://localhost:5175/baosys-ai/` | `8082` |
| **`5174`** | `examples/notes/baosys-notes-ui`（可选示例） | `http://localhost:5174/baosys-notes/` | `8081` |

---

## 3. 基础中间件端口

| 端口 | 中间件 | 说明 |
| :---: | :--- | :--- |
| **`5432`** | PostgreSQL 17（推荐 `pgvector/pgvector:pg17`） | 本地数据库 `app_db`（承载 `manager` / `ai` / `ai_runtime` 等独立 Schema） |
| **`6379`** | Redis 7（可选，CI/CD 默认关闭） | 见 [cicd/middleware/README.md](../cicd/middleware/README.md) |

---

## 4. 可选示例与新子系统预留端口

| 端口 | 模块 / 用途 | 说明 |
| :---: | :--- | :--- |
| **`8081`** / **`9091`** | `examples/notes`（`-Pexamples` 可选示例） | `baosys-notes-web`（`8081`）与 `baosys-notes-service`（`9091`），默认不打包进 `out/` |
| **`9093`** | 新建 Java 子系统默认服务端口 | [scripts/init-subsystem.cjs](../scripts/init-subsystem.cjs) 生成下一个业务子系统时的默认 `--service-port` |

---

## 5. 生产 CI/CD 容器内网端口

生产环境通过 [cicd/](../cicd/README.md) 容器编排运行在内部 Docker 网络中，**除 Nginx 网关入口外，各后端与中间件均不对外映射宿主机端口**：

- **对外统一入口**：Nginx（默认 `APP_HTTP_PORT=8080`，按路径分发 `/baosys-manager/` → `baosys-manager-web:8080`、`/baosys-ai/` → `baosys-ai-web:8082`）；
- **`baosys-ai-runtime` 容器内网端口**：固定监听容器内网 **`9093`**（不映射宿主机端口），由 [cicd/app/baosys-ai/compose.yml](../cicd/app/baosys-ai/compose.yml) 通过 `AI_RUNTIME_BASE_URL=http://baosys-ai-runtime:9093` 注入给 `baosys-ai`；
- **环境变量覆盖详情**：参见 [环境变量配置说明](environment-variables.md)。
