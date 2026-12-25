# BaoSys AI Runtime (`baosys-ai-runtime`)

BaoSys AI 智能中台的 **LangGraph 执行面**（Python 3.12 + FastAPI + LangGraph + PostgreSQL Checkpointer），与 Java 控制面 `baosys-ai-service` 解耦协作：

- 端口规划与本地/生产对照详见 **[全平台端口总览](../docs/ports.md)**（本地开发默认 `5050`，生产 Docker 容器内网 `9093`，不暴露至公网与 Nginx）；
- 所有内部调用强制校验 `X-Internal-Token` 并透传 `X-Trace-Id`；
- 严格遵循安全红线：**API Key、用户 JWT 与敏感密码明文绝不写入 LangGraph `State` 或 Checkpointer 数据库**。

## 快速启动

### 方式一：本机 `uv` 热重载（适合开发）

```bash
cd baosys-ai-runtime
cp .env.example .env
uv sync --extra dev
uv run uvicorn app.main:app --host 127.0.0.1 --port 5050 --reload
```

运行单元测试：

```bash
uv run pytest
```

### 方式二：Docker 一键拉起（本机无需安装 Python）

```bash
cd baosys-ai-runtime
docker compose -f docker-compose.local.yml up --build -d
```

### 方式三：随根目录 `startup.bat` / `startup.sh` 自动联动

在仓库根目录执行 `.\startup.bat`（或 `./startup.sh`）且包含 `baosys-ai.jar` 时，启动脚本会自动对齐 `AI_RUNTIME_BASE_URL` 与 `AI_RUNTIME_INTERNAL_TOKEN`：
- 若 `127.0.0.1:5050/health` 已在运行，直接复用；
- 否则按 `.venv` → `uv` → `docker compose` 顺序自动拉起并在 `Ctrl+C` 时一并停止。

如需独立手动启动 `baosys-ai-service` 连接本服务，配置以下环境变量即可：

```bash
AI_RUNTIME_BASE_URL=http://127.0.0.1:5050
AI_RUNTIME_INTERNAL_TOKEN=baosys-local-dev-runtime-token
```
