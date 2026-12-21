# BaoSys AI Runtime (`baosys-ai-runtime`)

BaoSys AI 智能中台的 **LangGraph 执行面**（Python 3.12 + FastAPI + LangGraph + PostgreSQL Checkpointer），与 Java 控制面 `baosys-ai-service` 解耦协作：

- 仅监听内网端口 `9093`，不直接暴露至公网与 Nginx；
- 所有内部调用强制校验 `X-Internal-Token` 并透传 `X-Trace-Id`；
- 严格遵循安全红线：**API Key、用户 JWT 与敏感密码明文绝不写入 LangGraph `State` 或 Checkpointer 数据库**。

## 快速启动

### 方式一：本机 `uv` 热重载（适合开发）

```bash
cd baosys-ai-runtime
cp .env.example .env
uv sync --extra dev
uv run uvicorn app.main:app --host 127.0.0.1 --port 9093 --reload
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

随后在启动 `baosys-ai-service` 时开启灰度开关即可对接真流式 LangGraph 引擎：

```bash
AI_RUNTIME_ENABLED=true
AI_RUNTIME_BASE_URL=http://127.0.0.1:9093
AI_RUNTIME_INTERNAL_TOKEN=baosys-local-dev-runtime-token
```
