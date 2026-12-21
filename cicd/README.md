# BaoSys 单机 CI/CD 与运行环境一键部署手册

本目录是一个**原地运行、零复制的单机自动化部署包**，面向小团队在一台 Linux 服务器上同时搭建 **Jenkins CI/CD 流水线** 与 **BaoSys 应用运行环境**（内置可选 PostgreSQL 17 + Nginx 统一路径路由）。

支持两种无缝衔接的交付方式：
- **默认原地零复制本地首发（不调用 Git）**：将整个 `baosys` 工程目录放到目标服务器（如 `/opt/baosys/`），在 `cicd/` 目录准备好 `cicd.env` 后运行 `install-cicd.sh` 装好 Jenkins 与配套运行环境。随后打开 Jenkins 页面，在 `baosys-deploy` 中直接点击构建（默认 `SOURCE_MODE=local`），Jenkins 容器会在挂载的工程目录原地编译打包并上线，全程零源码复制、无需联网拉取 Git 仓库。
- **后续 Git(SSH) 自动化迭代**：安装脚本会自动从当前工程 `.git` 读取 `GIT_REPO_URL` 与 `WATCH_BRANCH` 并回写到 `cicd.env`（默认 `TRIGGER_MODE=manual` 确保首版安全）。确认宿主机配置好无口令 SSH 密钥后，在 `cicd.env` 中将 `TRIGGER_MODE` 切换为 `both` / `poll` / `webhook` 并重跑 `install-cicd.sh`，即可启用 **Webhook 推送** 或 **SCM 定时轮询**，自动拉取最新代码、打包版本化镜像、滚动更新并探活（已部署过的同提交自动去重）。

---

## 1. 目录结构

```text
cicd/
├── install-cicd.sh                       # 【核心】一键安装/更新脚本（原地执行，检装 Docker、生成密钥/密码、初始化 DB/网络、启动 Jenkins）
├── uninstall-cicd.sh                     # 【核心】一键完全卸载脚本（清理当前实例容器、本地构建镜像、隔离网络与 runtime/，保留 cicd.env）
├── cicd.env.example                      # 统一配置模板（脱敏，复制为同目录 cicd.env 后使用）
├── README.md                             # 本文档
├── runtime/                              # 【运行期自动生成，已被 .gitignore 忽略】全部持久化数据与状态
│   ├── jenkins_home/                     # Jenkins 持久化数据
│   ├── cache/{m2,npm,node,frontend-dist}/ # Maven、npm、Node.js 与前端产物持久化缓存（前端无改动自动跳过重打）
│   ├── data/{keys,postgres,ssh}/         # JWT RSA 签名私钥、内置 PostgreSQL 数据与同步给 Jenkins 的只读 SSH 密钥目录
│   ├── logs/                             # 各应用服务与 Nginx 宿主机日志
│   └── state/                            # release.env / releases.log / last-deployed.state
├── jenkins/
│   ├── Dockerfile                        # 定制 Jenkins 镜像（内置 Git + JDK 25 + Maven 3.9 + Docker CLI + 预装插件）
│   ├── plugins.txt                       # 预装 Jenkins 插件清单
│   ├── settings.xml                      # Maven 镜像与持久化 .m2 缓存配置
│   ├── casc.yaml                         # JCasC 配置（自动初始化管理员、Webhook 推送与 SCM 轮询任务）
│   └── docker-compose.jenkins.yml        # Jenkins 容器编排（默认端口 20000）
├── deploy/
│   ├── docker-compose.app.yml            # 应用与可选内置数据库编排（baosys-postgres + baosys-manager + baosys-manager-web + baosys-nginx）
│   ├── docker-compose.pg-port.yml        # 可选内置 PostgreSQL 宿主机端口映射覆盖文件（仅 EXPOSE_POSTGRES_PORT=true 时启用）
│   └── nginx/
│       ├── nginx.conf                    # Nginx 主配置
│       ├── conf.d/default.conf           # 8080 统一入口与标准代理头
│       └── subsystems/
│           ├── 10-baosys-manager.conf    # baosys-manager 路由规则
│           └── 99-template.conf.disabled # 后续新增子系统路由模板
├── pipeline/
│   └── Jenkinsfile                       # 声明式 CI/CD 流水线（支持本地原地构建、Git 双触发去重、版本化构建、秒级回滚与探活）
└── scripts/
    └── GenerateSigningKey.java           # RSA-3072 JWKSet 签名私钥生成工具（仅首次生成，升级永久复用）
```

> **提示**：推荐直接将**整个 `baosys` 工程目录**放到目标服务器专供流水线使用（例如 `/opt/baosys/`），原地执行安装即可直接挂载源码原地构建（默认 `SOURCE_MODE=local`、`TRIGGER_MODE=manual`，零复制、不强制联网）。若工程为 `git clone` 所得且 `GIT_REPO_URL` 与 `WATCH_BRANCH` 同时留空，脚本会自动读取并回写至 `cicd.env`。如果只上传单独的 `cicd/` 目录，则需在 `cicd.env` 中同时配置 SSH 格式的 `GIT_REPO_URL` 与 `WATCH_BRANCH` 并在宿主机配好无口令 SSH 密钥。`cicd/cicd.env` 与 `cicd/runtime/` 均已被根目录 `.gitignore` 忽略。

---

## 2. 一键安装 CI/CD 环境与首版手动发布

将整个 `baosys` 代码工程目录放置到目标 Linux 服务器（支持 Ubuntu / Debian / CentOS / Rocky / AlmaLinux），在 `cicd/` 目录下准备好 `cicd.env` 后执行安装：

```bash
chmod +x cicd/install-cicd.sh

# 1. 准备配置文件（所有配置均统一在 cicd/cicd.env 中维护，脚本不接收命令行配置参数）
cp cicd/cicd.env.example cicd/cicd.env
vi cicd/cicd.env

# 2. 原地安装 / 更新 Jenkins 与配套运行环境（无参执行；后续修改 cicd/cicd.env 后重跑同一命令即可生效）
sudo bash cicd/install-cicd.sh
```

> **首次部署应用**：`install-cicd.sh` 仅负责安装好 Jenkins 流水线与配套环境（Docker、网络、JWT 密钥、PostgreSQL），**不会自动触发应用构建**。脚本完成后，打开终端输出的 Jenkins 地址 → 进入 **`baosys-deploy`** → 点击 **Build with Parameters**（默认 `SOURCE_MODE=local`）→ 点击 **Build** 即可完成首个版本编译上线。

常用配置项（均直接在 `cicd/cicd.env` 中修改后重跑 `sudo bash cicd/install-cicd.sh`）：
- **对外暴露内置 PostgreSQL 端口**：设 `EXPOSE_POSTGRES_PORT=true`（可按需修改 `POSTGRES_HOST_PORT`）
- **跳过数据库自动初始化**：设 `SKIP_DB_INIT=true`
- **指定其他本地工程目录或纯远程 Git 模式**：修改 `LOCAL_SOURCE_DIR` / `DEFAULT_SOURCE_MODE=git` / `GIT_REPO_URL` / `WATCH_BRANCH` / `TRIGGER_MODE`

**安装脚本自动化初始化流程（共 7 步）：**
1. **前置配置与端口检测**：检查同目录存在 `cicd.env`；前置检测 `JENKINS_PORT`、`APP_HTTP_PORT`（及可选 `POSTGRES_HOST_PORT`）占用情况，若被其他进程占用立即报错退出（当前实例自身占用则自动放行以支持平滑更新）；
2. **目录级命名空间隔离**：`NAMESPACE` 留空时默认取工程目录名（例如 `/opt/baosys-dev/cicd` → `baosys-dev`，Compose 项目 `baosys-dev-jenkins` / `baosys-dev-app`、网络 `baosys-dev-net`、本地镜像前缀 `baosys-dev-*`），同机放置多份工程目录并错开端口即可全隔离并存；
3. 检测并自动安装 Docker CE 与 Docker Compose v2；
4. **原地初始化运行时目录与配置持久化（零文件复制）**：在当前 `cicd/runtime/` 下创建持久化数据与状态目录，自动回写 `CICD_DIR`、`LOCAL_SOURCE_DIR` 与 `DOCKER_GID` 至 `cicd/cicd.env`：
   - `SERVER_HOST` 留空时自动探测本机局域网 IP；修改 `SERVER_HOST` 或端口后重跑自动同步默认 `APP_PUBLIC_ORIGIN`（自定义域名保留不变）；
   - `WEBHOOK_TOKEN`、`JENKINS_ADMIN_PASSWORD`、`DB_PASSWORD`、`DEFAULT_ADMIN_PASSWORD` 留空时**自动生成随机强密码**并写回同一份 `cicd/cicd.env`（后续重跑自动保留）；
   - `GIT_REPO_URL` 与 `WATCH_BRANCH` **要么同时配置，要么同时留空**（只配其一将报错退出）；两者都留空时自动从当前工程 `.git` 读取并回写至 `cicd.env`；
   - `TRIGGER_MODE` 留空时自动设为 `manual` 并回写（跳过 Git 连通与 SSH 权限检查；若宿主机已有 SSH 密钥仍会静默同步至 `cicd/runtime/data/ssh/`）；设为 `both` / `webhook` / `poll` 时，强制校验 `GIT_REPO_URL`（仅支持 SSH 地址）与 `WATCH_BRANCH` 均已配置，并校验宿主机无口令 SSH 密钥及目标分支远程连通权限；
5. 首次自动生成 RSA-3072 JWT 签名私钥 `cicd/runtime/data/keys/signing-jwks.json`（后续发版永久复用，不踢掉已登录会话）；
6. 创建/校对 Docker 隔离网络 `${NAMESPACE}-net`（子网冲突时自动顺延分配，并始终确保 `NGINX_STATIC_IP` 与 `GATEWAY_TRUSTED_PROXIES` 同步一致）；
7. 数据库与 Jenkins 准备：
   - `BUNDLED_POSTGRES=true`（默认）：自动拉起隔离的内置 PostgreSQL 17 容器（数据存于 `cicd/runtime/data/postgres`，默认不对外暴露 5432 端口）；`BUNDLED_POSTGRES=false` 时连接外部 PostgreSQL 并自动建库（失败立即报错中止）；
   - 按需构建并启动单机 Jenkins 容器（默认端口 `20000`；镜像与配置均未变更时重跑脚本不会重启现有 Jenkins 实例，避免打断正在运行的任务），挂载宿主机工程目录至 `/opt/baosys-cicd/source` 并通过 JCasC 自动创建 `baosys-deploy` 与 `baosys-branch-poller`。

---

## 3. 源码模式（`local` / `git`）与分支变更监控

### 3.1 双源码模式说明（`SOURCE_MODE`）

| 触发方式 | 实际使用的 `SOURCE_MODE` | 说明 |
| --- | --- | --- |
| **Jenkins 页面手动点击 Build（含首次部署）** | 默认 `local`（可下拉选 `git`） | 选 `local` 直接原地构建宿主机最新源码（改完代码无需重跑 `install-cicd.sh`），零复制且不调用 `git` 命令；选 `git` 从 `GIT_REPO_URL` 拉取 `TARGET_BRANCH` 到 Jenkins 工作区构建 |
| **Webhook 推送 / 定时轮询触发** | 自动切换为 `git` | 代表远端仓库产生新提交，自动从 `GIT_REPO_URL` 拉取最新代码构建并部署（同提交自动去重） |

### 3.2 远程分支变更监控（`TRIGGER_MODE`）与 SSH 认证

`GIT_REPO_URL`、`WATCH_BRANCH` 与 `TRIGGER_MODE` 遵循简洁的两段式规则：
1. **仓库与分支成对配置**：`GIT_REPO_URL` 与 `WATCH_BRANCH` 必须同时填写或同时留空（仅填其一会报错退出）；两者同时留空时，`install-cicd.sh` 自动从当前工程 `.git` 读取 `origin` 地址与当前分支并回写至 `cicd.env`。
2. **仅支持 SSH 密钥认证**：不再使用明文 `GIT_USERNAME` / `GIT_PASSWORD`。脚本会自动将宿主机 `~/.ssh` 中的私钥、公钥、`config`、`known_hosts` 同步至 `cicd/runtime/data/ssh/`（属主 `1000:1000`，严格权限）并只读挂载到 Jenkins 容器 `/var/jenkins_home/.ssh`。
3. **按 `TRIGGER_MODE` 决定是否强校验连通性**：

| `TRIGGER_MODE` | 工作方式 | 适用场景 |
| :--- | :--- | :--- |
| **`manual`（留空默认）** | 关闭 Webhook 与定时轮询，仅手动触发；**不做** Git 仓库连通与 SSH 权限校验（若宿主机已有 SSH 密钥会静默同步） | **首版快速本地验证 / 离线交付环境**。验证稳定后可修改 `TRIGGER_MODE` 并重跑 `install-cicd.sh` 平滑开启自动监控 |
| **`both`** | 同时启用 **Webhook 推送（秒级触发）** + **SCM 定时轮询（默认每 30 分钟兜底）**，安装期强校验 SSH 仓库与分支权限 | 通用推荐。首版用本地目录原地直接上线，后续推送/轮询自动走 `git` 增量更新；内置同一分支同一 Commit **自动去重** |
| **`webhook`** | 仅通过 Git 平台 Push Webhook 触发，`baosys-branch-poller` 自动停用，安装期强校验 SSH 仓库与分支权限 | 自建内网 Gitea/GitLab，或 Jenkins 拥有公网访问地址 |
| **`poll`** | 仅通过 Jenkins 原生 `baosys-branch-poller` 定时检测，无代码变更时不产生构建记录，安装期强校验 SSH 仓库与分支权限 | **无公网 IP 的公司内网服务器**对接 GitHub / Gitee / GitLab 云端仓库，免配置 Webhook |

> **如何从 `manual` 切换为 Git 自动监控（切勿在 Jenkins 页面手改）**：
> 因为 Jenkins 任务由 JCasC（`casc.yaml`）统一管理，在网页端手改配置会被容器重启覆盖。正确步骤：在宿主机配好无口令 SSH 密钥（确认 `GIT_REPO_URL` 为 `git@...` 或 `ssh://...` 格式）→ 编辑 `cicd/cicd.env` 将 `TRIGGER_MODE` 改为 `both` / `poll` / `webhook` → 重跑 `sudo bash cicd/install-cicd.sh` 即可原地生效（不影响运行中的应用容器，不丢失数据库与历史构建）。

### 3.3 配置 Webhook 推送（`both` 或 `webhook` 模式）

在 Gitea / Gitee / GitHub / GitLab 的仓库设置中添加 Webhook：

- **目标 URL**：`http://<SERVER_HOST>:<JENKINS_PORT>/generic-webhook-trigger/invoke?token=<WEBHOOK_TOKEN>`
  （安装完成后终端摘要会直接打印可直接复制的完整 URL）
- **HTTP 方法**：`POST`
- **内容类型**：`application/json`
- **触发事件**：仅勾选 **推送事件（Push）**

> **内网 Gitea 排查提示**：若 Gitea 测试推送提示 `forbidden` / `not allowed`，请在 Gitea 的 `app.ini` 中添加：
> ```ini
> [webhook]
> ALLOWED_HOST_LIST = private
> ```
> 重启 Gitea 即可。

### 3.4 定时轮询说明（`both` 或 `poll` 模式）

- 在 `cicd.env` 中配置 `POLL_SCM_CRON`（默认 `H/30 * * * *`，即每 30 分钟检查一次）。
- **SSH 密钥要求**：非 `manual` 模式下，仅支持 SSH 仓库地址（`git@host:org/repo.git` 或 `ssh://...`），且宿主机 `~/.ssh` 中需配置**无口令的部署私钥**并具备目标分支读权限；`install-cicd.sh` 会在安装期自动同步密钥并通过 `git ls-remote` 预检连通性与分支权限。

---

## 4. 日常运维操作

### 4.1 切换监控仓库 / 分支（或更新 CI/CD 配置）

直接修改当前目录的 `cicd/cicd.env`（如 `GIT_REPO_URL`、`WATCH_BRANCH`、`TRIGGER_MODE`、`EXPOSE_POSTGRES_PORT` 等），然后再次无参运行 `install-cicd.sh` 即可原地生效，已有密码、JWT 密钥、PostgreSQL 数据与 Jenkins 历史全部保留，且不会触发应用重新构建（Jenkins 镜像与配置无变化时也不会重启 Jenkins 容器）：

> **提示**：`Jenkinsfile` 由 JCasC 在 Jenkins 启动时同步至流水线定义。如果手动修改了 `cicd/pipeline/Jenkinsfile` 或 `cicd/jenkins/casc.yaml`，请重跑 `sudo bash cicd/install-cicd.sh`（或重启 Jenkins 容器）使新流水线定义生效；仅调整 `cicd/cicd.env` 中的运行与发布参数（如 `CSRF_ENABLED`、`KEEP_IMAGE_VERSIONS`、`HEALTHCHECK_TIMEOUT`、`USE_CN_MIRRORS`）在下次构建部署时即可自动读取生效。

```bash
vi cicd/cicd.env
sudo bash cicd/install-cicd.sh
```

### 4.2 手动构建或更新本地代码发版

- **本地代码发版**：直接覆盖/更新宿主机工程目录代码，登录 Jenkins `http://<SERVER_HOST>:20000` → 进入 **`baosys-deploy`** → 点击 **Build with Parameters**（`SOURCE_MODE` 默认 `local`）即可直接原地编译部署，**无需重跑 `install-cicd.sh`**。
- **远程分支发版**：将 `SOURCE_MODE` 下拉切为 `git` 并确认 `TARGET_BRANCH`。

### 4.3 查看历史版本与秒级回滚

每次成功部署会生成唯一版本号（格式：`<pom版本>-<分支/local>-b<构建号>-<短Commit或时间戳>`），默认保留最近 `KEEP_IMAGE_VERSIONS=5` 个历史镜像：

```bash
# 查看发版历史记录
cat cicd/runtime/state/releases.log
# 查看本机保留的镜像版本（将 <NAMESPACE> 替换为实际命名空间）
docker images "<NAMESPACE>-*"
```

回滚步骤：
- **自动回滚（默认开启 `AUTO_ROLLBACK=true`）**：当新版本在启动或健康检查阶段失败且存在上一稳定镜像版本时，流水线会自动将 `release.env` 与运行容器切回上一版本并验证恢复健康（失败版本不会写入 `releases.log`）。
- **手动秒级回滚**：在 Jenkins `baosys-deploy` 点击 **Build with Parameters** → `ACTION` 选 `rollback-only` → `ROLLBACK_VERSION` 填入目标版本号 → 点击 **Build**（跳过编译打包，约 15 秒完成容器切换与探活，不依赖外网与 Git 连通性）。

### 4.4 常用排查命令

```bash
# 查看当前实例容器运行状态（在工程根目录执行）
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml ps
docker compose --env-file cicd/cicd.env -f cicd/jenkins/docker-compose.jenkins.yml ps

# 查看各组件日志
docker compose --env-file cicd/cicd.env -f cicd/jenkins/docker-compose.jenkins.yml logs -f --tail 100
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-manager
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-manager-web
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-nginx

# 查看宿主机持久化日志目录
ls -lh cicd/runtime/logs/
```

### 4.5 完全卸载当前 CI/CD 环境

如需彻底清除当前实例的运行环境（恢复到未安装时的干净状态），执行同级卸载脚本：

```bash
# 交互确认（输入 yes 后执行）
sudo bash cicd/uninstall-cicd.sh

# 或跳过交互确认直接卸载
sudo bash cicd/uninstall-cicd.sh -y
```

卸载脚本仅按当前实例命名空间清理，**不会影响宿主机 Docker 服务、公共基础镜像或其他项目**：
- 停止并删除当前实例的所有容器（`${NAMESPACE}-jenkins`、`${NAMESPACE}-app`，含内置 PostgreSQL 与 Nginx）；
- 删除本地构建产生的所有镜像（`${IMAGE_PREFIX}-*`）；
- 删除当前实例的 Docker 隔离网络（`${DOCKER_NETWORK_NAME}`）；
- 彻底删除 `cicd/runtime/`（含数据库数据、Jenkins 历史、JWT 密钥与缓存）；
- **保留 `cicd/cicd.env`**，后续随时可直接重跑 `sudo bash cicd/install-cicd.sh` 重新安装。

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
   cp cicd/deploy/nginx/subsystems/99-template.conf.disabled \
      cicd/deploy/nginx/subsystems/20-baosys-notes.conf
   ```
   取消注释并将 `<slug>` 改为 `notes`、`<web_port>` 改为该子系统 Web 网关端口（如 `8081`）。
2. **扩展 `cicd/deploy/docker-compose.app.yml`**：追加新子系统 Service / Web 容器，接入 `baosys-net` 网络并配置对应 `GATEWAY_TRUSTED_PROXIES` 与系统目录环境变量。
3. **扩展 `cicd/pipeline/Jenkinsfile`**：在镜像打包、部署启动和健康探活阶段追加该子系统模块，触发一次构建即可通过 `http://<SERVER_HOST>:8080/baosys-notes/` 统一访问。

---

## 6. 生产与安全建议

- **网络与镜像加速**：中国大陆服务器保持 `USE_CN_MIRRORS=true`（阿里云 Docker/Maven + npmmirror + 清华 Jenkins 插件源）；如需改用稳定镜像站或企业私有 Harbor，可在 `cicd.env` 中配置 `DOCKER_REGISTRY_MIRRORS` 以及 `JENKINS_IMAGE` / `MAVEN_JDK_IMAGE` / `BASE_JRE_IMAGE` / `POSTGRES_IMAGE` / `NGINX_IMAGE` 等基础镜像覆写项。
- **构建提速与磁盘治理**：
  - 应用镜像已升级为 Spring Boot 4 分层 JAR 构建（配 `.dockerignore`）并在流水线并行打包；
  - `baosys-common-ui` 与 `baosys-manager-ui` 未改动时，流水线自动复用 `cicd/runtime/cache/frontend-dist` 跳过 `npm ci` 与前端编译（勾选 `FORCE_REBUILD` 可强制全量刷新前端）；
  - 每次发版后自动按 `KEEP_IMAGE_VERSIONS` 清理旧镜像、按 `DOCKER_BUILD_CACHE_LIMIT`（默认 `5GB`）裁剪 Build Cache，并将 `releases.log` 控制在最近 200 条内。
- **Jenkins 插件版本固化（可选）**：首次搭建完成并确认流水线正常运行后，可从已验证的 Jenkins 容器导出精确版本快照覆盖 `cicd/jenkins/plugins.txt`，实现未来重装 100% 一致：
  ```bash
  docker compose --env-file cicd/cicd.env -f cicd/jenkins/docker-compose.jenkins.yml exec -T baosys-jenkins \
    jenkins-plugin-cli --list --output txt > cicd/jenkins/plugins.txt
  ```
- **公网 HTTPS 部署**：默认 Nginx 宿主机端口监听 HTTP `8080`，适合小团队内网开发/测试机快速开箱体验；若使用 `APP_HTTP_PORT=80`，安装脚本会自动生成不带 `:80` 的 `APP_PUBLIC_ORIGIN` 以匹配 OAuth2/OIDC 校验。若直接暴露公网，建议在前端加装 TLS 证书（或宿主机反代终结 HTTPS），在 `cicd.env` 中配置 `APP_PUBLIC_ORIGIN=https://your-domain.example.com` 并开启 `CSRF_ENABLED=true`，将 `OAUTH2_CLIENT_SECRET_HASH` 替换为 `{bcrypt}...` 编码密钥，并在首次登录后关闭 `DEFAULT_ADMIN_ENABLED=false` 或修改初始管理员密码。
- **数据备份**：本机持久化状态均集中在 `cicd/cicd.env` 与 `cicd/runtime/`（含 `data/keys/signing-jwks.json`、`data/postgres/`、`jenkins_home/`、`state/`），定期备份即可完整恢复。
