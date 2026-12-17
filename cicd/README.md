# BaoSys 单机 CI/CD 与运行环境一键部署手册

本目录是一个**独立、自包含的单机自动化部署包**，面向小团队在一台 Linux 服务器上同时搭建 **Jenkins CI/CD 流水线** 与 **BaoSys 应用运行环境**（内置可选 PostgreSQL 17 + Nginx 统一路径路由）。

小团队只需把 `cicd/` 目录上传至一台全新或已有 Linux 服务器，配置仓库地址并运行安装脚本即可完成初始化；随后成员向指定分支提交代码，Jenkins 会自动通过 **Webhook 推送** 或 **SCM 定时轮询** 发现变更，拉取代码、执行 JDK 25 + 前端构建、打包版本化本地镜像、滚动更新本机容器并探活。

---

## 1. 目录结构

```text
cicd/
├── install-cicd.sh                       # 【核心】一键安装/重装脚本（检装 Docker、生成密钥/密码、初始化 DB/网络、启动 Jenkins）
├── cicd.env.example                      # 统一配置模板（脱敏，安装后持久化为 /opt/baosys-cicd/cicd.env）
├── README.md                             # 本文档
├── jenkins/
│   ├── Dockerfile                        # 定制 Jenkins 镜像（内置 Git + JDK 25 + Maven 3.9 + Docker CLI + 预装插件）
│   ├── plugins.txt                       # 预装 Jenkins 插件清单
│   ├── settings.xml                      # Maven 镜像与持久化 .m2 缓存配置
│   ├── casc.yaml                         # JCasC 配置（自动初始化管理员、Git 凭据、Webhook 推送与 SCM 轮询任务）
│   └── docker-compose.jenkins.yml        # Jenkins 容器编排（默认端口 20000）
├── deploy/
│   ├── docker-compose.app.yml            # 应用与可选内置数据库编排（baosys-postgres + baosys-manager + baosys-manager-web + baosys-nginx）
│   └── nginx/
│       ├── nginx.conf                    # Nginx 主配置
│       ├── conf.d/default.conf           # 8080 统一入口与标准代理头
│       └── subsystems/
│           ├── 10-baosys-manager.conf    # baosys-manager 路由规则
│           └── 99-template.conf.disabled # 后续新增子系统路由模板
├── pipeline/
│   └── Jenkinsfile                       # 声明式 CI/CD 流水线（含双触发去重、版本化构建、秒级回滚与健康探活）
└── scripts/
    └── GenerateSigningKey.java           # RSA-3072 JWKSet 签名私钥生成工具（仅首次生成，升级永久复用）
```

> **提示**：本目录自包含全部运维模板，无需在目标服务器上提前 `git clone` 源码仓库（源码由 Jenkins 自动拉取）。真实配置文件 `cicd/cicd.env` 已被根目录 `.gitignore` 忽略，请勿提交包含真实密码的配置。

---

## 2. 一键安装部署（单机同时搭建 CI/CD + 运行环境）

将 `cicd/` 目录上传至目标 Linux 服务器（支持 Ubuntu / Debian / CentOS / Rocky / AlmaLinux），先在 `cicd/` 目录下准备 `cicd.env`，再执行安装：

```bash
chmod +x cicd/install-cicd.sh

# 1. 准备配置文件（必须先创建 cicd/cicd.env，安装时会同步覆盖至 <INSTALL_DIR>/cicd.env）
cp cicd/cicd.env.example cicd/cicd.env
vi cicd/cicd.env

# 2. 执行安装（默认按 cicd/cicd.env 中的配置初始化，并自动拉起内置 PostgreSQL 17）
sudo bash cicd/install-cicd.sh

# 可选：通过命令行参数临时覆盖安装目录、仓库地址、分支或触发模式（覆盖结果同步写入目标 cicd.env）
sudo bash cicd/install-cicd.sh --repo https://gitee.com/your-org/baosys.git --branch main

# 仅使用定时轮询模式（适合无公网 IP 的内网服务器监控 GitHub/Gitee）
sudo bash cicd/install-cicd.sh --repo https://github.com/your-org/baosys.git --branch dev --trigger poll

# 同机多套环境并存隔离部署（以安装目录名作为 Docker 命名空间、网络与镜像前缀）
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-dev --repo https://github.com/your-org/baosys.git --branch dev
```

**安装脚本安全拦截与自动化初始化：**
1. **前置安全检查**：强制检查脚本同目录存在 `cicd.env`；拦截源目录与安装目录相同导致的自我覆盖；若目标 `INSTALL_DIR` 已存在且非空，弹出警告并要求二次确认（可传 `-y` / `--yes` 跳过）；前置检测 `JENKINS_PORT` 与 `APP_HTTP_PORT` 占用情况，发现占用立即报错退出；
2. **目录级命名空间隔离**：默认以 `INSTALL_DIR` 目录名作为 Docker 命名空间（例如 `/opt/baosys-dev` → Compose 项目 `baosys-dev-jenkins` / `baosys-dev-app`、网络 `baosys-dev-net`、本地镜像前缀 `baosys-dev-*`），同机部署多套互不冲突；
3. 检测并自动安装 Docker CE 与 Docker Compose v2；
4. 初始化持久化目录（默认 `/opt/baosys-cicd/`）并生成 `cicd.env`：
   - `SERVER_HOST` 留空时自动探测本机局域网 IP；
   - `WEBHOOK_TOKEN`、`JENKINS_ADMIN_PASSWORD`、`DB_PASSWORD`、`DEFAULT_ADMIN_PASSWORD` 留空时**自动生成随机强密码**并写回 `cicd.env`；
5. 首次自动生成 RSA-3072 JWT 签名私钥 `data/keys/signing-jwks.json`（后续发版永久复用，不踢掉已登录会话）；
6. 创建 Docker 隔离网络 `${NAMESPACE}-net`（子网冲突时自动顺延分配，并同步更新 `NGINX_STATIC_IP` 与 `GATEWAY_TRUSTED_PROXIES`）；
7. 数据库准备：
   - `BUNDLED_POSTGRES=true`（默认）：自动拉起隔离的内置 PostgreSQL 17 容器（不对外暴露 5432 端口），适合空白服务器零依赖启动；
   - `BUNDLED_POSTGRES=false`：连接 `DB_HOST` 指定的已有外部 PostgreSQL 并自动建库；
8. 构建并启动单机 Jenkins 容器（默认端口 `20000`），通过 JCasC 自动创建：
   - `baosys-deploy`：主构建与部署流水线；
   - `baosys-branch-poller`：SCM 分支定时轮询检测器。

---

## 3. 分支变更监控：推送（Webhook）与轮询（Poll）双模式

通过 `cicd.env` 中的 `TRIGGER_MODE` 选择分支变更发现方式：

| `TRIGGER_MODE` | 工作方式 | 适用场景 |
| --- | --- | --- |
| **`both`（默认）** | 同时启用 **Webhook 推送（秒级触发）** + **SCM 定时轮询（默认每 2 分钟兜底）** | 通用推荐。流水线内置同一分支同一 Commit **自动去重**（记录在 `deploy/last-deployed.state`），不会因推送和轮询先后到达而重复构建 |
| **`webhook`** | 仅通过 Git 平台 Push Webhook 触发，`baosys-branch-poller` 自动停用 | 自建内网 Gitea/GitLab，或 Jenkins 拥有公网访问地址 |
| **`poll`** | 仅通过 Jenkins 原生 `baosys-branch-poller` 定时 `git ls-remote` 检测，无代码变更时不产生构建记录 | **无公网 IP 的公司内网服务器**对接 GitHub / Gitee / GitLab 云端仓库，免配置 Webhook |

### 3.1 配置 Webhook 推送（`both` 或 `webhook` 模式）

在 Gitea / Gitee / GitHub / GitLab 的仓库设置中添加 Webhook：

- **目标 URL**：`http://<SERVER_HOST>:<JENKINS_PORT>/generic-webhook-trigger/invoke?token=<WEBHOOK_TOKEN>`
  （安装完成后终端摘要会直接打印可直接复制的完整 URL）
- **HTTP 方法**：`POST`
- **内容类型**：`application/json`
- **触发事件**：仅勾选 **推送事件（Push）**

工作原理：Git 推送时会发送包含 `ref`（如 `refs/heads/main`）和 `after`（最新提交 SHA）的 JSON；Jenkins 校验 `token` 与 `ref == refs/heads/${WATCH_BRANCH}`（同时忽略删除分支事件），命中后即刻启动 `baosys-deploy`。

> **内网 Gitea 排查提示**：若 Gitea 测试推送提示 `forbidden` / `not allowed`，请在 Gitea 的 `app.ini` 中添加：
> ```ini
> [webhook]
> ALLOWED_HOST_LIST = private
> ```
> 重启 Gitea 即可。

### 3.2 定时轮询说明（`both` 或 `poll` 模式）

- 在 `cicd.env` 中配置 `POLL_SCM_CRON`（默认 `H/2 * * * *`，即每 2 分钟检查一次）。
- **私有仓库**：在 `cicd.env` 填写 `GIT_USERNAME` 与 `GIT_PASSWORD`（GitHub / Gitee / GitLab 推荐使用 Personal Access Token）；**公开仓库**两者留空即可免密拉取。
- 首次安装完成后无需手工配置，轮询器会自动检测 `WATCH_BRANCH` 并触发首次构建部署；若无新提交，不会产生多余的构建记录。

---

## 4. 日常运维操作

### 4.1 切换监控仓库 / 分支（或同步更新 CI/CD 模板）

由于不同仓库或分支的 `cicd/` 目录本身可能已发生变化（例如 `Jenkinsfile`、`docker-compose.app.yml`、Nginx 路由或 Jenkins 插件清单），切换仓库或分支时请获取目标分支最新的 `cicd/` 目录，准备好该目录下的 `cicd.env`（重装已有内置数据库实例时请注意保持 `DB_PASSWORD` 等原密钥一致，可直接从原 `${INSTALL_DIR}/cicd.env` 拷回后修改），再重新执行 `install-cicd.sh`（会自动覆盖更新全部 CI/CD 模板与目标 `cicd.env` 并重建 Jenkins，保留密钥文件与数据目录）：

```bash
# 切换分支（先将目标配置准备好为 cicd/cicd.env）
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-cicd --branch dev

# 同时切换代码仓库 URL、分支与触发模式（both / webhook / poll）
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-cicd \
  --repo https://gitee.com/your-org/baosys.git --branch release/1.0 --trigger poll
```

### 4.2 手动构建或强制重建

登录 Jenkins `http://<SERVER_HOST>:20000` -> 进入 **`baosys-deploy`** -> 点击 **Build with Parameters**：
- `ACTION` 选择 `build-and-deploy`，确认 `TARGET_BRANCH`；
- 手动点击构建会自动跳过重复提交拦截；若需覆盖同版本也可显式勾选 `FORCE_REBUILD`。

### 4.3 查看历史版本与秒级回滚

每次成功部署会生成唯一版本号（格式：`<pom版本>-<分支>-b<构建号>-<短Commit>`，如 `1.0.0-main-b3-b3fd038`），默认保留最近 `KEEP_IMAGE_VERSIONS=5` 个历史镜像：

```bash
# 查看发版历史记录
cat /opt/baosys-cicd/deploy/releases.log
# 查看本机保留的镜像版本（前缀默认为命名空间，如 baosys-cicd 或 baosys-dev）
docker images "baosys-cicd-*"
```

回滚步骤：在 Jenkins `baosys-deploy` 点击 **Build with Parameters** -> `ACTION` 选 `rollback-only` -> `ROLLBACK_VERSION` 填入目标版本号 -> 点击 **Build**（跳过编译打包，约 15 秒完成容器切换与探活，不依赖外网与 Git 连通性）。

### 4.4 常用排查命令

```bash
# 查看当前实例容器运行状态（将 /opt/baosys-cicd 替换为你的实际 INSTALL_DIR）
docker compose --env-file /opt/baosys-cicd/cicd.env -f /opt/baosys-cicd/deploy/docker-compose.app.yml ps
docker compose --env-file /opt/baosys-cicd/cicd.env -f /opt/baosys-cicd/jenkins/docker-compose.jenkins.yml ps

# 查看各组件日志
docker compose --env-file /opt/baosys-cicd/cicd.env -f /opt/baosys-cicd/jenkins/docker-compose.jenkins.yml logs -f --tail 100
docker compose --env-file /opt/baosys-cicd/cicd.env -f /opt/baosys-cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-manager
docker compose --env-file /opt/baosys-cicd/cicd.env -f /opt/baosys-cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-manager-web
docker compose --env-file /opt/baosys-cicd/cicd.env -f /opt/baosys-cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-nginx

# 查看宿主机持久化日志目录
ls -lh /opt/baosys-cicd/logs/
```

---

## 5. 启用内置 AI 中台 & 接入新业务子系统

### 5.1 一键启用 AI 智能中台（`baosys-ai`）

为节省单机内存，默认 `ENABLE_AI=false`（仅部署 Manager 核心底座）。如需同步部署 `baosys-ai` 与 `baosys-ai-web`，只需在 `cicd.env` 中开启：

```env
ENABLE_AI=true
```

重新执行 `install-cicd.sh` 后，脚本会自动生成缺失的 `AI_CRYPTO_MASTER_KEY` 并启用 Nginx 路由 `20-baosys-ai.conf`，下次触发 `baosys-deploy` 流水线即可完成 AI 中台构建、探活与统一入口接入（`http://<SERVER_HOST>:8080/baosys-ai/`）。

### 5.2 接入自定义业务子系统（例如 `baosys-notes`）

按 [新子系统接入规范](../docs/subsystem-integration-guide.md) 完成子系统开发后，接入本单机流水线只需 3 步：

1. **新增 Nginx 子系统路由**：
   ```bash
   sudo cp /opt/baosys-cicd/deploy/nginx/subsystems/99-template.conf.disabled \
           /opt/baosys-cicd/deploy/nginx/subsystems/20-baosys-notes.conf
   ```
   取消注释并将 `<slug>` 改为 `notes`、`<web_port>` 改为该子系统 Web 网关端口（如 `8081`）。
2. **扩展 `/opt/baosys-cicd/deploy/docker-compose.app.yml`**：追加新子系统 Service / Web 容器，接入 `baosys-net` 网络并配置对应 `GATEWAY_TRUSTED_PROXIES` 与系统目录环境变量。
3. **扩展 `/opt/baosys-cicd/pipeline/Jenkinsfile`**：在镜像打包、部署启动和健康探活阶段追加该子系统模块，触发一次构建即可通过 `http://<SERVER_HOST>:8080/baosys-notes/` 统一访问。

---

## 6. 生产与安全建议

- **网络与镜像加速**：中国大陆服务器保持 `USE_CN_MIRRORS=true`（阿里云 Docker/Maven + npmmirror + 清华 Jenkins 插件源）；海外服务器在安装前将 `USE_CN_MIRRORS=false` 即可直连官方源。
- **公网 HTTPS 部署**：默认 Nginx 监听 HTTP `8080`，适合小团队内网开发/测试机快速开箱体验；若直接暴露公网，建议在前端加装 TLS 证书（或宿主机反代终结 HTTPS），在 `cicd.env` 中开启 `CSRF_ENABLED=true`，将 `OAUTH2_CLIENT_SECRET_HASH` 替换为 `{bcrypt}...` 编码密钥，并在首次登录后关闭 `DEFAULT_ADMIN_ENABLED=false` 或修改初始管理员密码。
- **数据备份**：本机持久化状态均集中在 `/opt/baosys-cicd/`（含 `cicd.env`、`data/keys/signing-jwks.json`、`data/postgres/`、`jenkins_home/`），定期备份该目录即可完整恢复。
