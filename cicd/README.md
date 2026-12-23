# BaoSys 单机 CI/CD 与运行环境一键部署手册

本目录采用**三层模块化、原地运行、全模块统一 `config-info.env`** 的单机自动化部署架构，方便小团队在一台 Linux 服务器上快速搭建与扩展 **Jenkins CI/CD 流水线**、**基础中间件** 与 **多业务子系统**：

- **基础层（`install-cicd.sh` + `jenkins/` + `gateway/`）**：自动检装 Docker、建隔离网络、启动 Jenkins 与统一 Nginx 入口框架；
- **中间件层（`middleware/*/`）**：独立运行在 `${NAMESPACE}-mw`，与业务发版隔离；每个中间件均由各自的 `config-info.env` 控制启动顺序（`ORDER`）、启停开关（`STATE=on|off`）以及是否对外公开宿主机端口（`EXPOSE_PORT=false|true`）；
- **业务应用层（`app/*/`）**：每个子系统一个独立文件夹（内聚 `config-info.env.example` + `compose.yml` + `nginx.conf` + 可选 `init.sh`），由 `config-info.env` 里的 `ORDER` 与 `STATE=on|off` 统一控制启动顺序和是否部署，**新增或开关子系统、中间件均无需修改 `install-cicd.sh` 与 `Jenkinsfile`**；
- **统一配置与密钥安全**：所有模块仅向 Git 提交 `config-info.env.example` 模板，全部运行期 `config-info.env`（含数据库密码、Redis 密码、管理员密码、AI 加密密钥等）均已被根目录 `.gitignore` 忽略；首次运行 `install-cicd.sh` 时会自动为缺失 `config-info.env` 的子模块复制生成一份（已存在绝不覆盖）。

---

## 1. 目录结构

```text
cicd/
├── install-cicd.sh                       # 【基础层】一键安装/更新脚本（无参执行：装 Docker、建网络、启中间件、初始化启用子系统、启 Jenkins）
├── uninstall-cicd.sh                     # 【基础层】一键完全卸载脚本（清理 -jenkins / -mw / -app 与 runtime/，保留全部 config-info.env）
├── config-info.env.example               # 全局统一配置模板（手动复制为同目录 config-info.env 后使用）
├── README.md                             # 本文档
│
├── jenkins/                              # 【CI 引擎】定制 Jenkins 镜像、插件、JCasC 与编排（默认端口 20000）
│   ├── Dockerfile
│   ├── plugins.txt
│   ├── settings.xml
│   ├── casc.yaml
│   └── docker-compose.jenkins.yml
│
├── pipeline/
│   └── Jenkinsfile                       # 【通用流水线】自动扫描 app/*/config-info.env 中 STATE=on 的子系统执行构建、打包、部署、探活与清理
│
├── gateway/                              # 【统一入口】Nginx 公共骨架（不含具体子系统路由）
│   ├── config-info.env.example           # 入口端口 APP_HTTP_PORT（默认 8080）、镜像与运行目录
│   ├── compose.yml
│   └── nginx/
│       ├── nginx.conf
│       └── conf.d/default.conf
│
├── middleware/                           # 【中间件层】独立项目 ${NAMESPACE}-mw，各目录统一支持 ORDER / STATE / EXPOSE_PORT
│   ├── README.md                         # 中间件规范与新增指南
│   ├── postgres/                         # ORDER=10, STATE=on, EXPOSE_PORT=false（默认启用，仅内网 5432 可见）
│   │   ├── config-info.env.example       # 内含默认 DB_HOST/DB_PORT/DB_NAME/DB_USERNAME/DB_PASSWORD
│   │   ├── compose.yml                   # PostgreSQL 17 + pgvector
│   │   ├── compose.port.yml              # EXPOSE_PORT=true 时自动叠加暴露宿主机端口
│   │   └── init.sh                       # 自动生成共享 DB_PASSWORD 写回本模块 config-info.env
│   └── redis/                            # ORDER=20, STATE=off, EXPOSE_PORT=false（默认关闭；改为 on 即可启用）
│       ├── config-info.env.example       # 内含默认 REDIS_HOST/REDIS_PORT/REDIS_PASSWORD
│       ├── compose.yml                   # Redis 7（AOF 持久化 + 强密码认证）
│       ├── compose.port.yml              # EXPOSE_PORT=true 时自动叠加暴露宿主机端口
│       └── init.sh                       # 自动生成 REDIS_PASSWORD 写回本模块 config-info.env
│
├── app/                                  # 【业务应用层】每个子系统独立目录，由 config-info.env 控制顺序与启停
│   ├── baosys-manager/                   # ORDER=10, STATE=on（默认启用）
│   │   ├── config-info.env.example
│   │   ├── compose.yml
│   │   ├── nginx.conf
│   │   ├── init.sh                       # 生成初始管理员密码与持久化 JWT 私钥
│   │   └── GenerateSigningKey.java
│   ├── baosys-ai/                        # ORDER=20, STATE=off（默认关闭以省内存；改为 on 即可启用）
│   │   ├── config-info.env.example
│   │   ├── compose.yml
│   │   ├── nginx.conf
│   │   └── init.sh                       # 自动生成 AI 加密主密钥与执行面通信令牌
│   └── template/                         # 新增子系统参考模板（扫描时自动跳过）
│       ├── config-info.env.example
│       ├── compose.yml
│       └── nginx.conf
│
└── runtime/                              # 【运行期自动生成，已被 .gitignore 忽略】全部持久化数据与状态
    ├── jenkins_home/                     # Jenkins 持久化数据
    ├── cache/{m2,npm}/                   # Maven 与 npm 持久化缓存
    ├── data/                             # 中间件与子系统持久化数据（postgres / redis / keys / ai-kb ...）
    ├── logs/                             # 各应用服务与 Nginx 宿主机日志
    ├── nginx/subsystems/                 # 自动汇总生成的已启用子系统 Nginx 路由
    └── state/                            # release.env / releases.log / last-deployed.state
```

> **提示**：可将整个仓库放到服务器，也可**只上传 `cicd/` 目录**独立部署。根目录与所有子模块的 `config-info.env` 以及 `cicd/runtime/` 均已被 `.gitignore` 忽略，不会误提交任何密码或环境配置。

---

## 2. 一键安装部署

在目标 Linux 服务器（支持 Ubuntu / Debian / CentOS / Rocky / AlmaLinux）的 `cicd/` 目录下准备好全局 `config-info.env` 后无参执行安装：

```bash
chmod +x cicd/install-cicd.sh

# 1. 复制并修改全局配置（其余子模块无需手动 cp，首次安装会自动从各自模板生成）
cp cicd/config-info.env.example cicd/config-info.env
vi cicd/config-info.env

# 2. 原地一键安装基础环境、中间件与 Jenkins（装完即止，首个应用版本由您在 Jenkins 手动触发）
sudo bash cicd/install-cicd.sh
```

> **子模块配置初始化说明**：
> - 首次运行 `install-cicd.sh` 时，会自动为 `gateway/`、`middleware/*/`、`app/*/` 下缺失 `config-info.env` 的模块从各自 `config-info.env.example` 复制生成（已存在绝不覆盖）；
> - 后续升级仓库如果模板新增了配置项，重跑 `install-cicd.sh` 时会自动打印 `[WARN]` 提醒缺失的键名；
> - 如需调整入口端口（`gateway/config-info.env`）、启停中间件或暴露中间件端口（`middleware/*/config-info.env`）、启停子系统（`app/*/config-info.env`），直接修改对应的 `config-info.env` 后重新无参执行 `sudo bash cicd/install-cicd.sh` 即可原地生效。

**安装脚本自动化初始化流程：**
1. **加载全局配置与基础/入口层端口检测**：一次性读取 `cicd/config-info.env`，自动初始化 `gateway/config-info.env`，检测 `JENKINS_PORT` 与 `APP_HTTP_PORT` 冲突与占用；
2. **自动检装 Docker CE 与 Docker Compose v2**；
3. **初始化目录、宿主机 Git 凭证热挂载与隔离网络** `${NAMESPACE}-net`；
4. **自动扫描 `middleware/*/`**：初始化各中间件 `config-info.env`，按 `ORDER` 升序过滤 `STATE=on`；若 `EXPOSE_PORT=true` 则自动检测 `HOST_PORTS` 冲突并叠加 `compose.port.yml`，随后在独立项目 `${NAMESPACE}-mw` 拉起所有启用中间件并等待就绪（若全部中间件设为 `STATE=off`，会温和停止旧 `-mw` 容器并保留 `runtime/data/` 数据）；
5. **自动扫描 `app/*/`**：初始化各子系统 `config-info.env`（自动跳过 `template/`），按 `ORDER` 升序过滤 `STATE=on`，执行端口检测、创建运行目录、运行可选 `init.sh`（自动生成 JWT 私钥 / AI 密钥等）、汇总生成 `runtime/nginx/subsystems/*.conf`；
6. **按需构建并启动 Jenkins**（默认端口 `20000`，镜像与配置无变化时不重启运行中实例），打印摘要并退出。

---

## 3. Git 认证（热挂载）与分支变更监控

### 3.1 Git 凭证准备（支持 SSH / HTTP / HTTPS，零明文配置）

Jenkins 容器直接以只读方式挂载宿主机用户家目录（`HOST_HOME`）下的两个标准目录：
- `${HOST_HOME}/.ssh` → `/var/jenkins_home/.ssh:ro`
- `${HOST_HOME}/.config/git` → `/var/jenkins_home/.config/git:ro`

无需在 `config-info.env` 或 Jenkins 网页端配置明文密码：
- **HTTP / HTTPS 私有仓库**：在宿主机执行一次：
  ```bash
  git config --global credential.helper store
  git ls-remote <你的Git仓库地址>   # 输入一次账号密码即可，写入 ~/.config/git/credentials 后容器实时生效
  ```
- **SSH 密钥仓库**：确保 `${HOST_HOME}/.ssh` 下有无口令私钥，并在宿主机执行一次 `git ls-remote <SSH地址>` 写入 `known_hosts`。
- **公开 HTTP / HTTPS 仓库**：直接填写仓库 URL 即可。

### 3.2 分支变更触发模式（`TRIGGER_MODE`）

| `TRIGGER_MODE` | 工作方式 | 适用场景 |
| :--- | :--- | :--- |
| **`manual`（留空默认）** | 关闭 Webhook 与定时轮询，仅手动触发 | 首版部署验证 / 按需手动发版 |
| **`both`** | 同时启用 **Webhook 推送** + **SCM 定时轮询（默认每 30 分钟）**，同提交自动去重 | 通用推荐 |
| **`webhook`** | 仅通过 Git 平台 Push Webhook 触发 | 自建内网 Gitea/GitLab，或 Jenkins 有可达地址 |
| **`poll`** | 仅通过 `baosys-branch-poller` 定时检测，无变更不产生构建记录 | 无公网 IP 的内网服务器对接云端仓库 |

> Webhook 目标 URL：`http://<SERVER_HOST>:<JENKINS_PORT>/generic-webhook-trigger/invoke?token=<WEBHOOK_TOKEN>`（`POST`，`application/json`，仅勾选 Push 事件）。

---

## 4. 模块化扩展指南（不改脚本与流水线）

### 4.1 开关中间件与端口暴露策略（`postgres` / `redis`）

每个中间件目录的 `config-info.env` 均支持完全对称的 3 个核心开关：

```ini
# 例如 cicd/middleware/postgres/config-info.env 或 cicd/middleware/redis/config-info.env
ORDER=10
STATE=on            # on: 启动内置容器 | off: 不启动内置容器（使用方自行在配置中填写外部地址）
EXPOSE_PORT=false   # false: 仅容器内网服务名可见 | true: 映射宿主机端口（自动做端口冲突检测）
```

- **仅使用容器内网**：保持 `STATE=on`、`EXPOSE_PORT=false`，业务容器默认自动复用该中间件里的 `DB_*` / `REDIS_*`，通过内网服务名（`baosys-postgres:5432`、`baosys-redis:6379`）连接；
- **需要宿主机或外部工具直连**：将 `EXPOSE_PORT=true`（可按需修改 `POSTGRES_BIND_IP`/`POSTGRES_HOST_PORT` 或 `REDIS_BIND_IP`/`REDIS_HOST_PORT`），重跑 `sudo bash cicd/install-cicd.sh` 即可；
- **全站改用外部已有数据库 / Redis**：在**同一个文件** `middleware/postgres/config-info.env`（或 `redis`）中将 `STATE=off` 并直接修改其中的 `DB_HOST/DB_PORT/DB_NAME/DB_USERNAME/DB_PASSWORD`（或 `REDIS_*`），所有子系统自动生效；
- **单个子系统独享不同数据库**：直接在目标子系统的 `app/<子系统>/config-info.env` 中填写带前缀的覆写项（如 `MANAGER_DB_HOST=...`、`AI_DB_HOST=...`），留空则默认继承中间件配置，互不干扰；
- 更多中间件新增规范详见 [middleware/README.md](middleware/README.md)。

### 4.2 开启或关闭已有业务子系统（例如 `baosys-ai`）

编辑对应子系统的 `config-info.env` 文件：

```ini
# cicd/app/baosys-ai/config-info.env
ORDER=20
STATE=on
```

- **从 `off` 改为 `on`**：先执行一次 `sudo bash cicd/install-cicd.sh`（自动创建目录并生成专属密钥），再在 Jenkins 点击 `baosys-deploy` → `Build with Parameters` 即可上线。
- **从 `on` 改为 `off`**：直接去 Jenkins 点击一次 `Build`（无需重跑 `install-cicd.sh`），流水线会自动摘除该子系统的 Nginx 路由并通过 `--remove-orphans` 停掉并清理旧容器。

### 4.3 新增一个业务子系统（例如 `baosys-notes`）

**无需修改 `install-cicd.sh` 和 `Jenkinsfile`**，只需复制模板目录：

```bash
cp -r cicd/app/template cicd/app/baosys-notes
```

修改新目录下的 3 个小文件（配置均为单行 `KEY=VALUE`，多值使用英文逗号 `,` 分隔）：
1. `config-info.env.example`：设置 `ORDER=30` 与 `STATE=on`，替换 `<slug>`、`<service_port>`、`<web_port>` 与展示名；
2. `compose.yml`：替换服务名、端口与环境变量（业务内部端口继续仅内网可见，统一走 Gateway）；
3. `nginx.conf`：替换子系统路径与网关端口；
4. 运行 `sudo bash cicd/install-cicd.sh`（自动复制生成 `config-info.env` 并初始化目录与路由），再在 Jenkins 点击 `Build` 即可上线。

---

## 5. 日常运维与排查

### 5.1 触发发版与一键秒级回滚
- **发版**：登录 Jenkins `http://<SERVER_HOST>:<JENKINS_PORT>` → `baosys-deploy` → `Build with Parameters` → `ACTION=build-and-deploy`。
- **查看历史版本**：`cat cicd/runtime/state/releases.log` 或 `docker images "<NAMESPACE>-*"`。
- **秒级回滚**：`ACTION` 选 `rollback-only`，填入目标 `ROLLBACK_VERSION`，点击 `Build`。

### 5.2 查看容器状态与日志

```bash
# 按三个独立命名空间查看运行状态（将 <NAMESPACE> 替换为 config-info.env 中的实际值）
docker ps --filter "label=com.docker.compose.project=<NAMESPACE>-jenkins"
docker ps --filter "label=com.docker.compose.project=<NAMESPACE>-mw"
docker ps --filter "label=com.docker.compose.project=<NAMESPACE>-app"

# 查看单容器日志
docker logs -f --tail 100 <容器名>

# 查看宿主机持久化日志
ls -lh cicd/runtime/logs/
```

### 5.3 完全卸载

```bash
sudo bash cicd/uninstall-cicd.sh      # 交互确认输入 yes
sudo bash cicd/uninstall-cicd.sh -y   # 跳过确认直接卸载
```

仅清理当前实例的 `-jenkins` / `-mw` / `-app` 容器、本地镜像、隔离网络与 `cicd/runtime/`，**保留根目录与所有子模块的 `config-info.env`**。

---

## 6. 中国大陆加速与生产建议

- **网络加速**：保持 `cicd/config-info.env` 中 `USE_CN_MIRRORS=true`（自动使用阿里云/清华 Docker CE、国内 Registry 加速、阿里云 Maven/PyPI、npmmirror、华为云/清华 Jenkins 插件源）；海外服务器设为 `false` 即可直连官方源。
- **公网 HTTPS 部署**：前置 HTTPS 反向代理时，在 `cicd/config-info.env` 设置 `APP_PUBLIC_ORIGIN=https://your-domain.example.com` 并开启 `CSRF_ENABLED=true`，在 `cicd/app/baosys-manager/config-info.env` 将 `OAUTH2_CLIENT_SECRET_HASH` 替换为 `{bcrypt}...`，并及时修改初始管理员密码。
- **数据备份**：定期备份全部 `config-info.env` 与 `cicd/runtime/` 即可完整恢复。
