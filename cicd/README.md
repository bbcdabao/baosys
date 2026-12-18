# BaoSys 单机 CI/CD 与运行环境一键部署手册

本目录是一个**原地运行、零复制的单机自动化部署包**，面向小团队在一台 Linux 服务器上同时搭建 **Jenkins CI/CD 流水线** 与 **BaoSys 应用运行环境**（内置可选 PostgreSQL 17 + Nginx 统一路径路由）。

支持两种无缝衔接的交付方式：
- **默认原地零复制本地首发（不调用 Git）**：将整个 `baosys` 工程目录放到目标服务器（如 `/opt/baosys/`），在 `cicd/` 目录准备好 `cicd.env` 后直接运行 `install-cicd.sh`。脚本直接在当前 `cicd/` 目录原地初始化运行时数据（`cicd/runtime/`），不复制任何脚本或源码；Jenkins 容器直接挂载工程目录原地执行首个本地版本构建并上线，全程零源码复制、无需联网拉取 Git 仓库。
- **后续 Git 自动化迭代**：若在 `cicd.env` 中配置了 `GIT_REPO_URL`，后续成员向指定分支提交代码时，Jenkins 会自动通过 **Webhook 推送** 或 **SCM 定时轮询** 发现变更并自动切换为 `git` 模式在 Jenkins 工作区拉取新代码、打包版本化镜像、滚动更新本机容器并探活（已部署过的同提交自动去重，不重复构建）。

---

## 1. 目录结构

```text
cicd/
├── install-cicd.sh                       # 【核心】一键安装/更新脚本（原地执行，检装 Docker、生成密钥/密码、初始化 DB/网络、启动 Jenkins）
├── cicd.env.example                      # 统一配置模板（脱敏，复制为同目录 cicd.env 后使用）
├── README.md                             # 本文档
├── runtime/                              # 【运行期自动生成，已被 .gitignore 忽略】全部持久化数据与状态
│   ├── jenkins_home/                     # Jenkins 持久化数据
│   ├── cache/{m2,npm,node}/              # Maven、npm 与 Node.js 持久化缓存（跨构建免重下）
│   ├── data/{keys,postgres}/             # JWT RSA 签名私钥与内置 PostgreSQL 数据目录
│   ├── logs/                             # 各应用服务与 Nginx 宿主机日志
│   └── state/                            # release.env / releases.log / last-deployed.state
├── jenkins/
│   ├── Dockerfile                        # 定制 Jenkins 镜像（内置 Git + JDK 25 + Maven 3.9 + Docker CLI + 预装插件）
│   ├── plugins.txt                       # 预装 Jenkins 插件清单
│   ├── settings.xml                      # Maven 镜像与持久化 .m2 缓存配置
│   ├── casc.yaml                         # JCasC 配置（自动初始化管理员、Git 凭据、Webhook 推送与 SCM 轮询任务）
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

> **提示**：推荐直接将**整个 `baosys` 工程目录**放到目标服务器专供流水线使用（例如 `/opt/baosys/`），原地执行安装即可直接挂载源码原地构建（默认 `SOURCE_MODE=local`，零复制、不调用 `git` 命令；甚至可将 `GIT_REPO_URL` 留空以纯本地模式运行）。如果只上传单独的 `cicd/` 目录，则需在 `cicd.env` 中配置有效的 `GIT_REPO_URL` 并由 Jenkins 远程拉取构建。`cicd/cicd.env` 与 `cicd/runtime/` 均已被根目录 `.gitignore` 忽略。

---

## 2. 一键安装部署（原地执行，默认本地零复制构建首版）

将整个 `baosys` 代码工程目录放置到目标 Linux 服务器（支持 Ubuntu / Debian / CentOS / Rocky / AlmaLinux），在 `cicd/` 目录下准备好 `cicd.env` 后直接执行安装：

```bash
chmod +x cicd/install-cicd.sh

# 1. 准备配置文件（直接在 cicd/ 目录下维护唯一一份 cicd.env，不再复制到其他安装目录）
cp cicd/cicd.env.example cicd/cicd.env
vi cicd/cicd.env

# 2. 原地一键安装并自动从当前工程目录零复制构建部署首个版本（默认 local 模式，不调用 git）
sudo bash cicd/install-cicd.sh

# 可选：暴露内置 PostgreSQL 端口到宿主机（默认不暴露；--expose-pg 使用默认 5432，或 --expose-pg-port 15432 指定端口）
sudo bash cicd/install-cicd.sh --expose-pg

# 可选：触发首版构建后直接退出前台等待（Jenkins 继续在后台构建）
sudo bash cicd/install-cicd.sh --no-wait

# 可选：仅初始化环境与 Jenkins，不自动触发首个版本构建
sudo bash cicd/install-cicd.sh --no-initial-build

# 可选：指定其他位置的本地工程目录，或同时配置后续自动拉取的远程仓库与触发模式
sudo bash cicd/install-cicd.sh --source-dir /srv/src/baosys --repo https://gitee.com/your-org/baosys.git --branch main --trigger both

# 可选：纯远程 Git 模式（仅上传了 cicd/ 目录，不从本地源码构建）
sudo bash cicd/install-cicd.sh --source-mode git --repo https://github.com/your-org/baosys.git --branch dev --trigger poll
```

**安装脚本自动化初始化流程：**
1. **前置配置与端口检测**：检查同目录存在 `cicd.env`；前置检测 `JENKINS_PORT`、`APP_HTTP_PORT`（及可选 `POSTGRES_HOST_PORT`）占用情况，若被其他进程占用立即报错退出（当前实例自身占用则自动放行以支持平滑更新）；
2. **目录级命名空间隔离**：`NAMESPACE` 留空时默认取工程目录名（例如 `/opt/baosys-dev/cicd` → `baosys-dev`，Compose 项目 `baosys-dev-jenkins` / `baosys-dev-app`、网络 `baosys-dev-net`、本地镜像前缀 `baosys-dev-*`），同机放置多份工程目录并错开端口即可全隔离并存；
3. 检测并自动安装 Docker CE 与 Docker Compose v2；
4. **原地初始化运行时目录（零文件复制）**：在当前 `cicd/runtime/` 下创建持久化数据与状态目录，自动回写 `CICD_DIR` 与 `LOCAL_SOURCE_DIR` 至 `cicd/cicd.env`：
   - `SERVER_HOST` 留空时自动探测本机局域网 IP；
   - `WEBHOOK_TOKEN`、`JENKINS_ADMIN_PASSWORD`、`DB_PASSWORD`、`DEFAULT_ADMIN_PASSWORD` 留空时**自动生成随机强密码**并写回同一份 `cicd/cicd.env`（后续重跑自动保留，不再出现密码被覆盖问题）；
   - 若未配置 `GIT_REPO_URL` 且检测到本地源码，自动切换为 `TRIGGER_MODE=manual` 纯本地模式，不报错退出；
5. 首次自动生成 RSA-3072 JWT 签名私钥 `cicd/runtime/data/keys/signing-jwks.json`（后续发版永久复用，不踢掉已登录会话）；
6. 创建 Docker 隔离网络 `${NAMESPACE}-net`（子网冲突时自动顺延分配，并同步更新 `NGINX_STATIC_IP` 与 `GATEWAY_TRUSTED_PROXIES`）；
7. 数据库准备：
   - `BUNDLED_POSTGRES=true`（默认）：自动拉起隔离的内置 PostgreSQL 17 容器（数据存于 `cicd/runtime/data/postgres`，默认 `EXPOSE_POSTGRES_PORT=false` 不对外暴露 5432 端口；如需外部直连，在 `cicd.env` 设 `EXPOSE_POSTGRES_PORT=true` 或传 `--expose-pg` / `--expose-pg-port <端口>`）；
   - `BUNDLED_POSTGRES=false`：连接 `DB_HOST` 指定的已有外部 PostgreSQL 并自动建库；
8. 构建并启动单机 Jenkins 容器（默认端口 `20000`），将宿主机工程目录直接挂载至容器内 `/opt/baosys-cicd/source`（零复制）并通过 JCasC 自动创建：
   - `baosys-deploy`：主构建与部署流水线（默认 `SOURCE_MODE=local`，同时支持 `git` 模式与一键回滚）；
   - `baosys-branch-poller`：SCM 分支定时轮询检测器（纯本地 `manual` 模式下自动停用）；
9. **首个本地版本自动构建上线**：Jenkins 就绪后默认自动调用 API 触发 `baosys-deploy` 以 `SOURCE_MODE=local` 直接在挂载的本地目录原地编译打包并部署上线（可在前台等待完成，等待期间按 `Ctrl+C` 仅退出等待不影响后台构建）。

---

## 3. 源码模式（`local` / `git`）与分支变更监控

### 3.1 双源码模式说明（`SOURCE_MODE`）

| 触发方式 | 实际使用的 `SOURCE_MODE` | 说明 |
| --- | --- | --- |
| **`install-cicd.sh` 首版自动触发** | `local`（默认） | 直接在挂载的本地工程目录原地编译打包，零复制且不调用 `git` 命令；部署成功后同步写入版本与防重状态 |
| **Jenkins 页面手动点击 Build** | 默认 `local`（可下拉选 `git`） | 选 `local` 直接原地构建宿主机最新源码（改完代码无需重跑 `install-cicd.sh`）；选 `git` 从 `GIT_REPO_URL` 拉取 `TARGET_BRANCH` 到 Jenkins 工作区构建 |
| **Webhook 推送 / 定时轮询触发** | 自动切换为 `git` | 代表远端仓库产生新提交，自动从 `GIT_REPO_URL` 拉取最新代码构建并部署（同提交自动去重） |

### 3.2 远程分支变更监控（`TRIGGER_MODE`）

通过 `cicd.env` 中的 `TRIGGER_MODE` 选择远程仓库分支变更发现方式：

| `TRIGGER_MODE` | 工作方式 | 适用场景 |
| --- | --- | --- |
| **`both`（默认）** | 同时启用 **Webhook 推送（秒级触发）** + **SCM 定时轮询（默认每 30 分钟兜底）** | 通用推荐。首版用本地目录原地直接上线，后续推送/轮询自动走 `git` 增量更新；内置同一分支同一 Commit **自动去重**（含本地首版与首次轮询去重） |
| **`webhook`** | 仅通过 Git 平台 Push Webhook 触发，`baosys-branch-poller` 自动停用 | 自建内网 Gitea/GitLab，或 Jenkins 拥有公网访问地址 |
| **`poll`** | 仅通过 Jenkins 原生 `baosys-branch-poller` 定时 `git ls-remote` 检测，无代码变更时不产生构建记录 | **无公网 IP 的公司内网服务器**对接 GitHub / Gitee / GitLab 云端仓库，免配置 Webhook |
| **`manual`** | 关闭 Webhook 与定时轮询，仅通过 `install-cicd.sh` 或 Jenkins 页面手动触发 | **纯本地 / 无外网交付环境**（`GIT_REPO_URL` 留空时自动启用此模式） |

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
- **私有仓库**：在 `cicd.env` 填写 `GIT_USERNAME` 与 `GIT_PASSWORD`（GitHub / Gitee / GitLab 推荐使用 Personal Access Token）；**公开仓库**两者留空即可免密拉取。

---

## 4. 日常运维操作

### 4.1 切换监控仓库 / 分支（或更新 CI/CD 配置）

直接修改当前目录的 `cicd/cicd.env`（或传入命令行覆盖参数）后重跑 `install-cicd.sh` 即可原地生效，已有密码、JWT 密钥、PostgreSQL 数据与 Jenkins 历史全部保留：

> **提示**：`Jenkinsfile` 由 JCasC 在 Jenkins 启动时同步至流水线定义。如果手动修改了 `cicd/pipeline/Jenkinsfile` 或 `cicd/jenkins/casc.yaml`，请重跑 `sudo bash cicd/install-cicd.sh --no-initial-build`（或重启 Jenkins 容器）使新流水线定义生效；仅调整 `cicd/cicd.env` 中的应用运行参数（如 `CSRF_ENABLED`、`KEEP_IMAGE_VERSIONS`）在下次构建部署时即可自动读取生效。

```bash
# 切换监控分支
sudo bash cicd/install-cicd.sh --branch dev --no-initial-build

# 同时切换代码仓库 URL、分支与触发模式（both / webhook / poll）
sudo bash cicd/install-cicd.sh \
  --repo https://gitee.com/your-org/baosys.git --branch release/1.0 --trigger poll --no-initial-build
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

回滚步骤：在 Jenkins `baosys-deploy` 点击 **Build with Parameters** → `ACTION` 选 `rollback-only` → `ROLLBACK_VERSION` 填入目标版本号 → 点击 **Build**（跳过编译打包，约 15 秒完成容器切换与探活，不依赖外网与 Git 连通性）。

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

---

## 5. 接入新业务子系统（例如 `baosys-notes`）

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

- **网络与镜像加速**：中国大陆服务器保持 `USE_CN_MIRRORS=true`（阿里云 Docker/Maven + npmmirror + 清华 Jenkins 插件源）；海外服务器在安装前将 `USE_CN_MIRRORS=false` 即可直连官方源。
- **公网 HTTPS 部署**：默认 Nginx 宿主机端口监听 HTTP `8080`，适合小团队内网开发/测试机快速开箱体验；若使用 `APP_HTTP_PORT=80`，安装脚本会自动生成不带 `:80` 的 `APP_PUBLIC_ORIGIN` 以匹配 OAuth2/OIDC 校验。若直接暴露公网，建议在前端加装 TLS 证书（或宿主机反代终结 HTTPS），在 `cicd.env` 中配置 `APP_PUBLIC_ORIGIN=https://your-domain.example.com` 并开启 `CSRF_ENABLED=true`，将 `OAUTH2_CLIENT_SECRET_HASH` 替换为 `{bcrypt}...` 编码密钥，并在首次登录后关闭 `DEFAULT_ADMIN_ENABLED=false` 或修改初始管理员密码。
- **数据备份**：本机持久化状态均集中在 `cicd/cicd.env` 与 `cicd/runtime/`（含 `data/keys/signing-jwks.json`、`data/postgres/`、`jenkins_home/`、`state/`），定期备份即可完整恢复。
