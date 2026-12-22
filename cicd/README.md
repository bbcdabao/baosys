# BaoSys 单机 CI/CD 与运行环境一键部署手册

本目录是一个**原地运行、精简的单机自动化部署包**，面向小团队在一台 Linux 服务器上快速搭建 **Jenkins CI/CD 流水线** 与 **BaoSys 应用运行环境**（内置可选 PostgreSQL 17 + `pgvector`、Nginx 统一路径路由、可选一键启用 AI 智能中台）。

核心流程只有三步：
1. **一键安装基础环境与 Jenkins**：运行 `install-cicd.sh`，完成 Docker、网络、数据库、JWT 密钥与 Jenkins 启动后即结束；
2. **宿主机准备 Git 凭证（按需，热生效）**：支持 **SSH / HTTP / HTTPS** 任意协议，无需在 `cicd.env` 填写明文密码；容器直接只读挂载宿主机 `~/.ssh` 与 `~/.config/git`，您在宿主机放好 SSH 密钥或执行一次 `git ls-remote` 缓存密码，Jenkins 容器内立刻生效；
3. **手动触发首版构建 & 启用自动监控**：登录 Jenkins 点击 `baosys-deploy` → `Build with Parameters` 拉起首个版本，后续可按需通过 Webhook 推送或 SCM 定时轮询自动构建部署与秒级回滚。

---

## 1. 目录结构

```text
cicd/
├── install-cicd.sh                       # 【核心】一键安装/更新脚本（检装 Docker、生成密钥/密码、初始化 DB/网络、启动 Jenkins）
├── uninstall-cicd.sh                     # 【核心】一键完全卸载脚本（清理当前实例容器、本地构建镜像、隔离网络与 runtime/，保留 cicd.env）
├── cicd.env.example                      # 统一配置模板（脱敏，复制为同目录 cicd.env 后使用）
├── README.md                             # 本文档
├── runtime/                              # 【运行期自动生成，已被 .gitignore 忽略】全部持久化数据与状态
│   ├── jenkins_home/                     # Jenkins 持久化数据
│   ├── cache/{m2,npm}/                   # Maven 与 npm 持久化缓存
│   ├── data/{keys,postgres,ai-kb}/       # JWT RSA 签名私钥、内置 PostgreSQL 数据与 AI 知识库文档
│   ├── logs/                             # 各应用服务与 Nginx 宿主机日志
│   └── state/                            # release.env / releases.log / last-deployed.state
├── jenkins/
│   ├── Dockerfile                        # 定制 Jenkins 镜像（内置 Git + JDK 25 + Maven 3.9 + Docker CLI + 预装插件）
│   ├── plugins.txt                       # 预装 Jenkins 插件清单
│   ├── settings.xml                      # Maven 镜像与持久化 .m2 缓存配置
│   ├── casc.yaml                         # JCasC 配置（自动初始化管理员、Webhook 推送与 SCM 轮询任务）
│   └── docker-compose.jenkins.yml        # Jenkins 容器编排（默认端口 20000，只读挂载宿主机 ~/.ssh 与 ~/.config/git）
├── deploy/
│   ├── docker-compose.app.yml            # 应用与可选内置数据库编排（baosys-postgres + baosys-manager* + 可选 baosys-ai* + baosys-nginx）
│   ├── docker-compose.pg-port.yml        # 可选内置 PostgreSQL 宿主机端口映射覆盖文件（仅 EXPOSE_POSTGRES_PORT=true 时启用）
│   └── nginx/
│       ├── nginx.conf                    # Nginx 主配置
│       ├── conf.d/default.conf           # 8080 统一入口与标准代理头
│       └── subsystems/
│           ├── 10-baosys-manager.conf    # baosys-manager 路由规则
│           ├── 20-baosys-ai.conf.disabled # baosys-ai 路由规则（ENABLE_AI=true 时自动启用）
│           └── 99-template.conf.disabled # 后续新增子系统路由模板
├── pipeline/
│   └── Jenkinsfile                       # 声明式 CI/CD 流水线（支持任意 Git 协议拉取、双触发去重、版本化构建、秒级回滚与探活）
└── scripts/
    └── GenerateSigningKey.java           # RSA-3072 JWKSet 签名私钥生成工具（仅首次生成，升级永久复用）
```

> **提示**：可将整个仓库放到服务器，也可**只上传 `cicd/` 目录**独立部署。若上级目录包含 `.git` 且 `GIT_REPO_URL` 与 `WATCH_BRANCH` 同时留空，脚本会自动读取并回写至 `cicd.env`。`cicd/cicd.env` 与 `cicd/runtime/` 均已被根目录 `.gitignore` 忽略。

---

## 2. 一键安装部署

在目标 Linux 服务器（支持 Ubuntu / Debian / CentOS / Rocky / AlmaLinux）的 `cicd/` 目录下准备好 `cicd.env` 后执行安装：

```bash
chmod +x cicd/install-cicd.sh

# 1. 准备配置文件（直接在 cicd/ 目录下维护唯一一份 cicd.env）
cp cicd/cicd.env.example cicd/cicd.env
vi cicd/cicd.env

# 2. 原地一键安装基础环境与 Jenkins（装完即止，首个版本由您在 Jenkins 手动触发）
sudo bash cicd/install-cicd.sh

# 可选：同时启用 AI 智能中台（baosys-ai-runtime + baosys-ai + baosys-ai-web）
sudo bash cicd/install-cicd.sh --enable-ai

# 可选：暴露内置 PostgreSQL 端口到宿主机（默认不暴露；--expose-pg 使用默认 5432，或 --expose-pg-port 5444 指定端口）
sudo bash cicd/install-cicd.sh --expose-pg-port 5444

# 可选：通过命令行指定仓库地址、分支与触发模式（支持 SSH / HTTP / HTTPS）
sudo bash cicd/install-cicd.sh \
  --repo https://github.com/your-org/baosys.git --branch main --trigger both
```

**安装脚本自动化初始化流程：**
1. **前置配置与端口检测**：检查同目录存在 `cicd.env`；前置检测 `JENKINS_PORT`、`APP_HTTP_PORT`（及可选 `POSTGRES_HOST_PORT`）占用情况，冲突即中止；
2. **目录级命名空间隔离**：`NAMESPACE` 留空时默认取工程目录名（Compose 项目 `${NAMESPACE}-jenkins` / `${NAMESPACE}-app`、网络 `${NAMESPACE}-net`、镜像前缀 `${NAMESPACE}-*`），同机多套环境错开端口即可全隔离并存；
3. **自动检装 Docker CE 与 Docker Compose v2**；
4. **原地初始化目录与配置**：
   - 创建 `cicd/runtime/` 运行时目录，自动回写 `CICD_DIR`、`HOST_HOME` 与 `DOCKER_GID`；
   - 确保宿主机 `${HOST_HOME}/.ssh` 与 `${HOST_HOME}/.config/git` 目录存在并初始化凭证占位文件（不改动已有密钥）；
   - `SERVER_HOST` 留空自动探测本机局域网 IP，并同步 `APP_PUBLIC_ORIGIN`（80 端口自动省略 `:80`，已设自定义域名不覆盖）；各类密码与 Token 留空时**自动生成随机强密码**并写回 `cicd.env`（重跑不覆盖）；
   - `GIT_REPO_URL` 与 `WATCH_BRANCH` 必须成对配置或同时留空（留空自动从上级 `.git` 探测）；不限制协议、不在安装期强检 Git 连通性；
   - 若 `ENABLE_AI=true`，自动生成 `AI_CRYPTO_MASTER_KEY` 与 `AI_RUNTIME_INTERNAL_TOKEN` 并启用 `20-baosys-ai.conf`；
5. **生成持久化 JWT RSA 签名私钥** `cicd/runtime/data/keys/signing-jwks.json`（升级永久复用）；
6. **创建 Docker 隔离网络** `${NAMESPACE}-net`（子网冲突时自动顺延分配）；
7. **准备数据库**：内置 PostgreSQL 17 统一默认使用 `pgvector/pgvector:pg17`（随时开启 AI 中台无需换库镜像），或自动初始化外部 PostgreSQL；
8. **按需构建并启动 Jenkins 容器**（默认端口 `20000`；镜像与配置均无变化时重跑不重启已有实例），通过 JCasC 自动创建 `baosys-deploy` 流水线与 `baosys-branch-poller` 轮询任务，随后打印完整访问信息并退出。

---

## 3. Git 认证（热挂载）与分支变更监控

### 3.1 Git 凭证准备（支持 SSH / HTTP / HTTPS，零明文配置）

Jenkins 容器直接以只读方式挂载宿主机当前用户家目录（`HOST_HOME`）下的两个标准目录：
- `${HOST_HOME}/.ssh` → `/var/jenkins_home/.ssh:ro`
- `${HOST_HOME}/.config/git` → `/var/jenkins_home/.config/git:ro`

您无需在 `cicd.env` 或 Jenkins 网页端填写任何 Git 账号密码：

- **方式 A：HTTP / HTTPS 私有仓库（凭证缓存，推荐）**
  在宿主机执行一次（Linux 下使用 Git 内置 `store` 持久化凭证）：
  ```bash
  git config --global credential.helper store
  git ls-remote <你的Git仓库地址>   # 或在源码目录执行一次 git pull，输入一次账号密码即可
  ```
  - 凭证会写入 `~/.config/git/credentials`，**Jenkins 容器内立刻实时生效，无需重启容器或重跑安装脚本**；日后修改密码只需宿主机重新 `git pull` 一次即可。
  - 若宿主机此前已生成过旧路径 `~/.git-credentials`，安装脚本会自动复制一份初始凭证到 `~/.config/git/credentials`；建议执行一次 `mv ~/.git-credentials ~/.config/git/credentials` 统一路径，确保后续改密自动同步。

- **方式 B：SSH 密钥仓库**
  确保 `${HOST_HOME}/.ssh` 下已有无口令私钥，并在宿主机执行过一次 `git ls-remote <你的SSH仓库地址>` 将目标主机指纹写入 `known_hosts` 即可。

- **方式 C：公开免密 HTTP/HTTPS 仓库**
  无需任何额外凭证配置，直接填写仓库 URL 即可。

> **权限说明**：Jenkins 容器内进程以 UID `1000` 运行（大多数 Ubuntu/Debian 服务器首个普通用户即为 UID `1000`，可直接读取 `600` 权限凭证）。若宿主机用户非 UID `1000`，需保证目标凭证文件对 UID `1000` 可读。

### 3.2 分支变更触发模式（`TRIGGER_MODE`）

| `TRIGGER_MODE` | 工作方式 | 适用场景 |
| :--- | :--- | :--- |
| **`manual`（留空默认）** | 关闭 Webhook 与定时轮询，仅手动触发 | 首版部署验证 / 按需手动发版 |
| **`both`** | 同时启用 **Webhook 推送（秒级触发）** + **SCM 定时轮询（默认每 30 分钟兜底）**，同提交自动去重 | 通用推荐 |
| **`webhook`** | 仅通过 Git 平台 Push Webhook 触发，`baosys-branch-poller` 自动停用 | 自建内网 Gitea/GitLab，或 Jenkins 有可达地址 |
| **`poll`** | 仅通过 `baosys-branch-poller` 定时检测，无代码变更时不产生构建记录 | 无公网 IP 的内网服务器对接云端仓库 |

> **修改触发模式或分支（切勿在 Jenkins 网页端手改）**：
> Jenkins 任务由 JCasC（`casc.yaml`）统一管理。修改 `cicd/cicd.env`（或加命令行参数）后重跑 `sudo bash cicd/install-cicd.sh` 即可原地生效（不影响运行中的应用容器，不丢失数据库与历史构建）。

### 3.3 配置 Webhook 推送（`both` 或 `webhook` 模式）

在 Gitea / Gitee / GitHub / GitLab 的仓库设置中添加 Webhook：
- **目标 URL**：`http://<SERVER_HOST>:<JENKINS_PORT>/generic-webhook-trigger/invoke?token=<WEBHOOK_TOKEN>`
- **HTTP 方法**：`POST`
- **内容类型**：`application/json`
- **触发事件**：仅勾选 **推送事件（Push）**

> **内网 Gitea 排查提示**：若 Gitea 测试推送提示 `forbidden` / `not allowed`，请在 Gitea 的 `app.ini` 中添加：
> ```ini
> [webhook]
> ALLOWED_HOST_LIST = private
> ```
> 重启 Gitea 即可。

---

## 4. 日常运维操作

### 4.1 手动触发首版构建与日常发版

1. 打开 Jenkins：`http://<SERVER_HOST>:<JENKINS_PORT>`，使用 `cicd.env` 中的管理员账号登录；
2. 进入 **`baosys-deploy`** → 点击 **Build with Parameters**；
3. 确认 `TARGET_BRANCH`（默认取 `WATCH_BRANCH`）与 `ACTION=build-and-deploy`，点击 **Build**，即可查看实时构建、打包与健康探活日志。

### 4.2 切换监控仓库 / 分支 / 开关 AI 中台

直接修改 `cicd/cicd.env` 或通过命令行覆盖后重跑 `install-cicd.sh` 即可原地更新：

```bash
# 切换监控分支
sudo bash cicd/install-cicd.sh --branch dev

# 启用 AI 智能中台（自动生成密钥并启用 Nginx /baosys-ai/ 路由，之后在 Jenkins 触发一次构建即可上线）
sudo bash cicd/install-cicd.sh --enable-ai

# 切换仓库 URL、分支与触发模式
sudo bash cicd/install-cicd.sh \
  --repo https://github.com/your-org/baosys.git --branch release/1.0 --trigger poll
```

### 4.3 查看历史版本与秒级回滚

每次成功部署会生成唯一版本号（格式：`<pom版本>-<分支>-b<构建号>-<短Commit>`），默认保留最近 `KEEP_IMAGE_VERSIONS=5` 个历史镜像：

```bash
# 查看发版历史记录
cat cicd/runtime/state/releases.log
# 查看本机保留的镜像版本（将 <NAMESPACE> 替换为实际命名空间）
docker images "<NAMESPACE>-*"
```

回滚步骤：在 Jenkins `baosys-deploy` 点击 **Build with Parameters** → `ACTION` 选 `rollback-only` → `ROLLBACK_VERSION` 填入目标版本号 → 点击 **Build**（跳过编译打包，约 15 秒完成容器切换与探活，不依赖外网与 Git 连通性）。

### 4.4 常用排查命令

```bash
# 查看当前实例容器运行状态
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml ps
docker compose --env-file cicd/cicd.env -f cicd/jenkins/docker-compose.jenkins.yml ps

# 查看各组件日志
docker compose --env-file cicd/cicd.env -f cicd/jenkins/docker-compose.jenkins.yml logs -f --tail 100
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-manager
docker compose --env-file cicd/cicd.env --env-file cicd/runtime/state/release.env -f cicd/deploy/docker-compose.app.yml logs -f --tail 100 baosys-nginx

# 查看宿主机持久化日志目录
ls -lh cicd/runtime/logs/
```

### 4.5 完全卸载当前 CI/CD 环境

```bash
# 交互确认（输入 yes 后执行）
sudo bash cicd/uninstall-cicd.sh

# 或跳过交互确认直接卸载
sudo bash cicd/uninstall-cicd.sh -y
```

卸载脚本仅清理当前实例命名空间下的容器、本地镜像、隔离网络与 `cicd/runtime/`，**保留 `cicd/cicd.env`**，不影响宿主机 Docker 服务、公共基础镜像或其他项目。

---

## 5. 接入新业务子系统（例如 `baosys-notes`）

按 [新子系统接入规范](../docs/subsystem-integration-guide.md) 完成子系统开发后，接入本单机流水线只需 3 步：

1. **新增 Nginx 子系统路由**：
   ```bash
   cp cicd/deploy/nginx/subsystems/99-template.conf.disabled \
      cicd/deploy/nginx/subsystems/30-baosys-notes.conf
   ```
   取消注释并将 `<slug>` 改为 `notes`、`<web_port>` 改为该子系统 Web 网关端口（如 `8083`）。
2. **扩展 `cicd/deploy/docker-compose.app.yml`**：追加新子系统 Service / Web 容器，接入 `baosys-net` 网络并配置对应 `GATEWAY_TRUSTED_PROXIES`。
3. **扩展 `cicd/pipeline/Jenkinsfile`**：在镜像打包、部署启动和健康探活阶段追加该子系统模块，触发一次构建即可通过 `http://<SERVER_HOST>:8080/baosys-notes/` 统一访问。

---

## 6. 中国大陆访问加速与安全建议

- **一键切换中国大陆镜像源（`USE_CN_MIRRORS`）**：
  - `USE_CN_MIRRORS=true`（默认）：自动使用 **阿里云/清华 Docker CE 源** + **国内 Registry 加速** + **阿里云 Maven 源** + **npmmirror (Node/npm)** + **华为云/清华 Jenkins 插件源** + **阿里云 PyPI 源（AI 执行面）**；
  - `USE_CN_MIRRORS=false`：海外服务器直接全部回切官方源。
- **公网 HTTPS 部署**：默认 Nginx 宿主机端口监听 HTTP `8080`（容器内部 8080）；若直接暴露公网，建议在前端加装 TLS 证书（或宿主机反代终结 HTTPS），在 `cicd.env` 中设置 `APP_PUBLIC_ORIGIN=https://your-domain.example.com`、开启 `CSRF_ENABLED=true`，将 `OAUTH2_CLIENT_SECRET_HASH` 替换为 `{bcrypt}...` 编码密钥，并在首次登录后关闭 `DEFAULT_ADMIN_ENABLED=false` 或修改初始管理员密码。
- **数据备份**：本机持久化状态均集中在 `cicd/cicd.env` 与 `cicd/runtime/`（含 `data/keys/signing-jwks.json`、`data/postgres/`、`data/ai-kb/`、`jenkins_home/`、`state/`），定期备份即可完整恢复。
