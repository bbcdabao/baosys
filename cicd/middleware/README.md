# 中间件模块说明

本目录（`cicd/middleware/`）集中管理所有基础中间件容器，与业务应用分属不同的 Docker Compose 项目（`${NAMESPACE}-mw`），**业务流水线发版不会重启或清理本目录下的中间件容器**。

## 统一约定

每个中间件子目录遵循完全一致的结构与配置规范：

| 文件 | 必选 | 说明 |
| :--- | :---: | :--- |
| `config-info.env.example` | 是 | 提交到 Git 的配置模板（单行 `KEY=VALUE`，多值用逗号 `,` 分隔） |
| `config-info.env` | 自动生成 | 首次运行 `install-cicd.sh` 自动从模板复制（已被 `.gitignore` 忽略，已存在绝不覆盖） |
| `compose.yml` | 是 | 中间件容器编排（默认不映射宿主机端口，仅接入 `${DOCKER_NETWORK_NAME}` 内网） |
| `compose.port.yml` | 可选 | 当 `EXPOSE_PORT=true` 时由 `install-cicd.sh` 自动叠加，用于向宿主机公开端口 |
| `init.sh` | 可选 | 仅当 `STATE=on` 时执行，用于自动生成随机密码并登记摘要信息 |

核心开关字段（位于每个中间件的 `config-info.env`）：
- `ORDER`：启动优先级整数（越小越靠前，默认 `50`）；
- `STATE`：`on`（启动内置容器并自动生成留空密码）| `off`（不启动内置容器，但本文件内的 `DB_*` / `REDIS_*` 仍作为全站默认连接配置注入业务层，可直接填写外部地址）；
- `EXPOSE_PORT`：`false`（默认，仅容器内网可见）| `true`（叠加 `compose.port.yml` 映射宿主机端口，并自动对 `HOST_PORTS` 执行冲突与占用检测）。

> 业务子系统可在各自的 `app/<子系统>/config-info.env` 中留空以默认复用本目录中间件连接配置，或填写带子系统前缀的覆写项（如 `MANAGER_DB_HOST`、`AI_DB_HOST`）单独连其他实例，互不干扰。

> 当 `middleware/` 下所有中间件均设为 `STATE=off` 时，重跑 `install-cicd.sh` 会自动温和停止旧的 `${NAMESPACE}-mw` 容器，并**保留 `cicd/runtime/data/` 中的持久化数据**。

---

## 内置中间件一览

| 目录 | 默认 `ORDER` | 默认 `STATE` | 默认 `EXPOSE_PORT` | 内网地址 |
| :--- | :---: | :---: | :---: | :--- |
| `postgres/` | `10` | `on` | `false` | `baosys-postgres:5432`（PostgreSQL 17 + pgvector） |
| `redis/` | `20` | `off` | `false` | `baosys-redis:6379`（Redis 7，启用后自动生成 `REDIS_PASSWORD`） |

---

## 如何新增一个中间件（以 MinIO 为例）

只需新建目录 `cicd/middleware/minio/`，参考 `redis/` 放入以下文件，然后重跑 `sudo bash cicd/install-cicd.sh` 即可：

### 1. `cicd/middleware/minio/config-info.env.example`
```ini
ORDER=30
STATE=off

EXPOSE_PORT=false
MINIO_BIND_IP=0.0.0.0
MINIO_API_PORT=9000
MINIO_CONSOLE_PORT=9001

MINIO_IMAGE=minio/minio:latest
MINIO_ROOT_USER=baosys
MINIO_ROOT_PASSWORD=

RUNTIME_DIRS=data/minio
HOST_PORTS=MINIO_API_PORT:9000,MINIO_CONSOLE_PORT:9001
```

### 2. `cicd/middleware/minio/compose.yml` 与 `compose.port.yml`
- `compose.yml` 定义服务本体、持久化卷 `${CICD_DIR}/runtime/data/minio`、健康检查，并加入外部网络 `${DOCKER_NETWORK_NAME}`（不写 `ports:`）；
- `compose.port.yml` 仅补充 `ports:` 映射（如 `${MINIO_BIND_IP:-0.0.0.0}:${MINIO_API_PORT:-9000}:9000`），在 `EXPOSE_PORT=true` 时自动叠加。

### 3. 可选：`cicd/middleware/minio/init.sh`
```bash
ensure_secret "${MW_ENV_FILE}" "MINIO_ROOT_PASSWORD" 24
MODULE_SUMMARY_NOTES+=("MinIO 对象存储|baosys-minio:9000 (${MINIO_ROOT_USER} / ${MINIO_ROOT_PASSWORD})")
```
