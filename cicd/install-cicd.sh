#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD + 运行环境一键部署脚本（支持同机多套目录命名空间隔离）
# 功能：
#   1. 前置校验：防止 SCRIPT_DIR 与 INSTALL_DIR 相同、已有非空目录二次确认、前置端口占用硬拦截
#   2. 自动以 INSTALL_DIR 目录名作为 Docker 命名空间（隔离容器项目名、隔离网络、本地镜像前缀）
#   3. 检测并自动安装 Docker & Docker Compose v2（支持 Ubuntu/Debian/CentOS/Rocky/AlmaLinux）
#   4. 初始化持久化目录与统一配置文件 ${INSTALL_DIR}/cicd.env（自动生成缺失的随机强密码）
#   5. 首次自动生成持久化 JWT 签名私钥 signing-jwks.json（已存在不覆盖）
#   6. 创建独立 Docker 固定子网（冲突时自动顺延分配并同步 Nginx 固定 IP 与网关可信代理）
#   7. 自动拉起内置 PostgreSQL 17 容器（BUNDLED_POSTGRES=true）或初始化外部 PostgreSQL 数据库
#   8. 构建并启动定制单机 Jenkins 容器（内置 Git + JDK 25 + Maven 3.9 + Docker CLI）
#
# 用法：
#   bash install-cicd.sh [--install-dir <安装目录>] [--repo <仓库地址>] [--branch <分支名>]
#                        [--trigger <both|webhook|poll>] [--env-file <自定义env文件>]
#                        [--skip-db-init] [-y|--yes]
# ==============================================================================
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
INSTALL_DIR="${INSTALL_DIR:-/opt/baosys-cicd}"
OVERRIDE_INSTALL_DIR=""
OVERRIDE_REPO=""
OVERRIDE_BRANCH=""
OVERRIDE_TRIGGER=""
CUSTOM_ENV_FILE=""
SKIP_DB_INIT="false"
AUTO_CONFIRM="false"

while [[ $# -gt 0 ]]; do
    case "$1" in
        --install-dir)
            OVERRIDE_INSTALL_DIR="${2:?--install-dir 需要指定安装目录}"
            shift 2
            ;;
        --repo)
            OVERRIDE_REPO="${2:?--repo 需要指定 Git 仓库地址}"
            shift 2
            ;;
        --branch)
            OVERRIDE_BRANCH="${2:?--branch 需要指定分支名}"
            shift 2
            ;;
        --trigger)
            OVERRIDE_TRIGGER="${2:?--trigger 需要指定 both / webhook / poll}"
            shift 2
            ;;
        --env-file)
            CUSTOM_ENV_FILE="${2:?--env-file 需要指定配置文件路径}"
            shift 2
            ;;
        --skip-db-init)
            SKIP_DB_INIT="true"
            shift
            ;;
        -y|--yes)
            AUTO_CONFIRM="true"
            shift
            ;;
        -h|--help)
            sed -n '2,18p' "$0"
            exit 0
            ;;
        *)
            echo "[ERROR] 未知参数: $1" >&2
            exit 1
            ;;
    esac
done

log()  { echo -e "\033[1;32m[BAOSYS-CICD]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[1;31m[ERROR]\033[0m $*" >&2; }

SUDO=""
if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    if command -v sudo >/dev/null 2>&1; then
        SUDO="sudo"
    else
        err "当前非 root 用户且未安装 sudo，请使用 root 运行本脚本。"
        exit 1
    fi
fi

# 写入或更新 env 文件中的键值（单行精确替换，避免特殊字符破坏 sed）
set_env_value() {
    local file="$1"
    local key="$2"
    local val="$3"
    local escaped_val
    escaped_val="$(printf '%s' "${val}" | sed 's/[&|\\]/\\&/g')"
    if grep -q "^${key}=" "${file}"; then
        ${SUDO} sed -i "s|^${key}=.*|${key}=${escaped_val}|" "${file}"
    else
        printf '%s=%s\n' "${key}" "${val}" | ${SUDO} tee -a "${file}" >/dev/null
    fi
}

read_env_value() {
    local file="$1"
    local key="$2"
    grep -E "^${key}=" "${file}" 2>/dev/null | tail -n 1 | cut -d'=' -f2- | tr -d '\r' || true
}

generate_secret() {
    local length="${1:-24}"
    if command -v openssl >/dev/null 2>&1; then
        openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | head -c "${length}"
    else
        LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c "${length}"
    fi
}

normalize_dir_path() {
    local p="$1"
    p="${p%/}"
    [[ -z "${p}" ]] && p="/"
    printf '%s' "${p}"
}

sanitize_namespace() {
    local raw="$1"
    printf '%s' "${raw}" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9_-]+/-/g; s/^[^a-z0-9]+//; s/[-_]+$//'
}

# 提前读取 INSTALL_DIR、NAMESPACE、端口与镜像源开关，以便在任何改动前完成安全拦截
pre_read_bootstrap_vars() {
    local candidate=""
    if [[ -n "${CUSTOM_ENV_FILE}" && -f "${CUSTOM_ENV_FILE}" ]]; then
        candidate="${CUSTOM_ENV_FILE}"
    elif [[ -n "${OVERRIDE_INSTALL_DIR}" && -f "${OVERRIDE_INSTALL_DIR}/cicd.env" ]]; then
        candidate="${OVERRIDE_INSTALL_DIR}/cicd.env"
    elif [[ -f "${INSTALL_DIR}/cicd.env" ]]; then
        candidate="${INSTALL_DIR}/cicd.env"
    elif [[ -f "${SCRIPT_DIR}/cicd.env" ]]; then
        candidate="${SCRIPT_DIR}/cicd.env"
    elif [[ -f "${SCRIPT_DIR}/cicd.env.example" ]]; then
        candidate="${SCRIPT_DIR}/cicd.env.example"
    fi

    if [[ -n "${candidate}" ]]; then
        local env_install_dir env_cn_mirrors env_jenkins_port env_app_port env_ns
        env_install_dir="$(read_env_value "${candidate}" "INSTALL_DIR")"
        env_cn_mirrors="$(read_env_value "${candidate}" "USE_CN_MIRRORS")"
        env_jenkins_port="$(read_env_value "${candidate}" "JENKINS_PORT")"
        env_app_port="$(read_env_value "${candidate}" "APP_HTTP_PORT")"
        env_ns="$(read_env_value "${candidate}" "NAMESPACE")"

        if [[ -z "${OVERRIDE_INSTALL_DIR}" && -n "${env_install_dir}" ]]; then
            INSTALL_DIR="${env_install_dir}"
        fi
        USE_CN_MIRRORS="${env_cn_mirrors:-${USE_CN_MIRRORS:-true}}"
        JENKINS_PORT="${JENKINS_PORT:-${env_jenkins_port:-20000}}"
        APP_HTTP_PORT="${APP_HTTP_PORT:-${env_app_port:-8080}}"
        NAMESPACE="${env_ns:-}"
    else
        USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
        JENKINS_PORT="${JENKINS_PORT:-20000}"
        APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
        NAMESPACE=""
    fi

    if [[ -n "${OVERRIDE_INSTALL_DIR}" ]]; then
        INSTALL_DIR="${OVERRIDE_INSTALL_DIR}"
    fi
    INSTALL_DIR="$(normalize_dir_path "${INSTALL_DIR}")"

    if [[ -z "${NAMESPACE}" ]]; then
        NAMESPACE="$(sanitize_namespace "$(basename "${INSTALL_DIR}")")"
    else
        NAMESPACE="$(sanitize_namespace "${NAMESPACE}")"
    fi

    if [[ -z "${NAMESPACE}" ]]; then
        err "无法从安装目录 [${INSTALL_DIR}] 推导合法的 Docker 命名空间，请使用英文/数字目录名（如 /opt/baosys-dev）。"
        exit 1
    fi

    log "目标安装目录: ${INSTALL_DIR} | Docker 命名空间: ${NAMESPACE}"
}

# ------------------------------------------------------------------------------
# Step 0: 前置安全拦截（防自覆盖、目录存在警告二次确认、端口占用硬拦截）
# ------------------------------------------------------------------------------
check_self_overwrite() {
    local norm_script_dir
    norm_script_dir="$(normalize_dir_path "${SCRIPT_DIR}")"
    if [[ "${norm_script_dir}" == "${INSTALL_DIR}" ]]; then
        err "安装源目录 (SCRIPT_DIR=${norm_script_dir}) 与目标安装目录 (INSTALL_DIR=${INSTALL_DIR}) 相同！"
        err "请将 cicd 安装包放在临时目录（如 /tmp/cicd）中运行，或通过 --install-dir 指定不同的目标目录。"
        exit 1
    fi
}

confirm_existing_install_dir() {
    if [[ -d "${INSTALL_DIR}" ]] && [[ -n "$(${SUDO} ls -A "${INSTALL_DIR}" 2>/dev/null || true)" ]]; then
        echo ""
        warn "================================================================================"
        warn "检测到目标安装目录已存在且非空：${INSTALL_DIR}"
        warn "继续执行将更新该目录下的模板与流水线脚本（保留已有的 cicd.env、密钥与数据目录）。"
        warn "若您计划部署一套全新的独立环境，请按 N 取消并改用新的目录（例如 --install-dir /opt/baosys-dev）。"
        warn "================================================================================"
        if [[ "${AUTO_CONFIRM}" == "true" ]]; then
            warn "已指定 -y/--yes，跳过交互确认并继续安装。"
            return 0
        fi
        if [[ ! -t 0 ]]; then
            err "当前为非交互终端且目录 ${INSTALL_DIR} 已存在，已中止安装以防误覆盖（确认覆盖请显式传入 --yes）。"
            exit 1
        fi
        local answer=""
        read -r -p "确认继续在现有目录 [${INSTALL_DIR}] 上执行安装/更新吗？[y/N]: " answer
        case "${answer}" in
            y|Y|yes|YES)
                log "已确认继续在 ${INSTALL_DIR} 执行安装。"
                ;;
            *)
                err "用户已取消安装，未对系统做任何改动。"
                exit 1
                ;;
        esac
    fi
}

is_port_listening() {
    local port="$1"
    if command -v ss >/dev/null 2>&1; then
        ss -H -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$"
        return $?
    elif command -v netstat >/dev/null 2>&1; then
        netstat -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$"
        return $?
    elif command -v lsof >/dev/null 2>&1; then
        lsof -nP -iTCP:"${port}" -sTCP:LISTEN >/dev/null 2>&1
        return $?
    fi
    return 1
}

check_ports() {
    if [[ "${JENKINS_PORT}" == "${APP_HTTP_PORT}" ]]; then
        err "JENKINS_PORT (${JENKINS_PORT}) 与 APP_HTTP_PORT (${APP_HTTP_PORT}) 不能相同，请修改配置后重试。"
        exit 1
    fi

    local has_conflict="false"
    if is_port_listening "${JENKINS_PORT}"; then
        err "端口 ${JENKINS_PORT} (JENKINS_PORT) 已被占用，安装已中止！请先释放该端口或在 cicd.env 中修改 JENKINS_PORT。"
        has_conflict="true"
    fi
    if is_port_listening "${APP_HTTP_PORT}"; then
        err "端口 ${APP_HTTP_PORT} (APP_HTTP_PORT) 已被占用，安装已中止！请先释放该端口或在 cicd.env 中修改 APP_HTTP_PORT。"
        has_conflict="true"
    fi

    if [[ "${has_conflict}" == "true" ]]; then
        exit 1
    fi
    log "前置端口检测通过：JENKINS_PORT=${JENKINS_PORT}, APP_HTTP_PORT=${APP_HTTP_PORT} 均可用。"
}

# ------------------------------------------------------------------------------
# Step 1: 检测并自动安装 Docker & Docker Compose Plugin
# ------------------------------------------------------------------------------
install_docker() {
    log "未检测到 Docker，开始自动安装 Docker CE 与 Docker Compose 插件..."
    local os_id="unknown"
    if [[ -f /etc/os-release ]]; then
        # shellcheck disable=SC1091
        source /etc/os-release
        os_id="${ID:-unknown}"
    fi

    local docker_mirror_base="https://download.docker.com/linux"
    if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
        docker_mirror_base="https://mirrors.aliyun.com/docker-ce/linux"
    fi

    case "${os_id}" in
        ubuntu|debian)
            ${SUDO} apt-get update -y
            ${SUDO} apt-get install -y ca-certificates curl gnupg lsb-release
            ${SUDO} install -m 0755 -d /etc/apt/keyrings
            curl -fsSL "${docker_mirror_base}/${os_id}/gpg" | ${SUDO} gpg --dearmor --yes -o /etc/apt/keyrings/docker.gpg
            ${SUDO} chmod a+r /etc/apt/keyrings/docker.gpg
            echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] ${docker_mirror_base}/${os_id} $(. /etc/os-release && echo "${VERSION_CODENAME}") stable" \
                | ${SUDO} tee /etc/apt/sources.list.d/docker.list >/dev/null
            ${SUDO} apt-get update -y
            ${SUDO} apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
            ;;
        centos|rhel|rocky|almalinux|ol)
            ${SUDO} yum install -y yum-utils curl
            ${SUDO} yum-config-manager --add-repo "${docker_mirror_base}/centos/docker-ce.repo"
            ${SUDO} yum install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
            ;;
        *)
            warn "未匹配到常见发行版 (${os_id})，使用官方脚本自动安装 Docker..."
            if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
                curl -fsSL https://get.docker.com | ${SUDO} sh -s -- --mirror Aliyun
            else
                curl -fsSL https://get.docker.com | ${SUDO} sh
            fi
            ;;
    esac

    if [[ ! -f /etc/docker/daemon.json ]]; then
        ${SUDO} mkdir -p /etc/docker
        if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
            log "写入默认 Docker 日志与镜像加速配置 /etc/docker/daemon.json..."
            cat <<'EOF' | ${SUDO} tee /etc/docker/daemon.json >/dev/null
{
  "registry-mirrors": [
    "https://docker.m.daocloud.io"
  ],
  "log-driver": "json-file",
  "log-opts": {
    "max-size": "50m",
    "max-file": "3"
  }
}
EOF
        else
            log "写入默认 Docker 日志配置 /etc/docker/daemon.json..."
            cat <<'EOF' | ${SUDO} tee /etc/docker/daemon.json >/dev/null
{
  "log-driver": "json-file",
  "log-opts": {
    "max-size": "50m",
    "max-file": "3"
  }
}
EOF
        fi
    fi

    ${SUDO} systemctl enable --now docker
    if [[ -n "${SUDO_USER:-}" ]]; then
        ${SUDO} usermod -aG docker "${SUDO_USER}" || true
    elif [[ "${USER:-}" != "root" && -n "${USER:-}" ]]; then
        ${SUDO} usermod -aG docker "${USER}" || true
    fi
    log "Docker 安装并启动完成。"
}

ensure_docker() {
    if ! command -v docker >/dev/null 2>&1; then
        install_docker
    else
        log "检测到已安装 Docker: $(docker --version)"
    fi

    if ! ${SUDO} docker info >/dev/null 2>&1; then
        log "Docker 服务未运行，尝试启动..."
        ${SUDO} systemctl enable --now docker
    fi

    if ! ${SUDO} docker compose version >/dev/null 2>&1; then
        warn "未检测到 docker compose v2 插件，尝试自动补装..."
        if command -v apt-get >/dev/null 2>&1; then
            ${SUDO} apt-get update -y && ${SUDO} apt-get install -y docker-compose-plugin
        elif command -v yum >/dev/null 2>&1; then
            ${SUDO} yum install -y docker-compose-plugin
        else
            err "无法自动安装 docker-compose-plugin，请手动安装后重试。"
            exit 1
        fi
    fi
    log "Docker Compose 版本: $(${SUDO} docker compose version)"
}

# ------------------------------------------------------------------------------
# Step 2: 初始化目录结构与配置文件
# ------------------------------------------------------------------------------
init_directories_and_files() {
    log "初始化部署目录: ${INSTALL_DIR}"
    ${SUDO} mkdir -p \
        "${INSTALL_DIR}/jenkins" \
        "${INSTALL_DIR}/jenkins_home" \
        "${INSTALL_DIR}/cache/m2" \
        "${INSTALL_DIR}/cache/npm" \
        "${INSTALL_DIR}/deploy/nginx/conf.d" \
        "${INSTALL_DIR}/deploy/nginx/subsystems" \
        "${INSTALL_DIR}/pipeline" \
        "${INSTALL_DIR}/scripts" \
        "${INSTALL_DIR}/data/keys" \
        "${INSTALL_DIR}/data/postgres" \
        "${INSTALL_DIR}/logs/baosys-manager" \
        "${INSTALL_DIR}/logs/baosys-manager-web" \
        "${INSTALL_DIR}/logs/nginx"

    # 同步模板文件（保留用户已有的 cicd.env / release.env / releases.log / 密钥 / 数据库数据）
    ${SUDO} cp -rf "${SCRIPT_DIR}/jenkins/." "${INSTALL_DIR}/jenkins/"
    ${SUDO} cp -rf "${SCRIPT_DIR}/deploy/docker-compose.app.yml" "${INSTALL_DIR}/deploy/"
    ${SUDO} cp -rf "${SCRIPT_DIR}/deploy/nginx/." "${INSTALL_DIR}/deploy/nginx/"
    ${SUDO} cp -rf "${SCRIPT_DIR}/pipeline/." "${INSTALL_DIR}/pipeline/"
    ${SUDO} cp -rf "${SCRIPT_DIR}/scripts/." "${INSTALL_DIR}/scripts/"
    if [[ -f "${SCRIPT_DIR}/switch-branch.sh" ]]; then
        ${SUDO} cp -f "${SCRIPT_DIR}/switch-branch.sh" "${INSTALL_DIR}/switch-branch.sh"
        ${SUDO} chmod +x "${INSTALL_DIR}/switch-branch.sh"
    fi

    # 配置文件处理
    local env_file="${INSTALL_DIR}/cicd.env"
    if [[ -n "${CUSTOM_ENV_FILE}" ]]; then
        log "使用自定义配置文件: ${CUSTOM_ENV_FILE}"
        ${SUDO} cp -f "${CUSTOM_ENV_FILE}" "${env_file}"
    elif [[ ! -f "${env_file}" ]]; then
        if [[ -f "${SCRIPT_DIR}/cicd.env" ]]; then
            ${SUDO} cp -f "${SCRIPT_DIR}/cicd.env" "${env_file}"
        else
            ${SUDO} cp -f "${SCRIPT_DIR}/cicd.env.example" "${env_file}"
        fi
        log "已生成初始配置文件: ${env_file}"
    else
        log "保留已存在的配置文件: ${env_file}"
    fi

    # 确保所有脚本和配置文件为 LF 换行
    ${SUDO} find "${INSTALL_DIR}/jenkins" "${INSTALL_DIR}/deploy" "${INSTALL_DIR}/pipeline" "${INSTALL_DIR}/scripts" \
        -type f -exec sed -i 's/\r$//' {} +
    ${SUDO} sed -i 's/\r$//' "${env_file}"

    # 同步 INSTALL_DIR、NAMESPACE 及命令行覆盖参数
    set_env_value "${env_file}" "INSTALL_DIR" "${INSTALL_DIR}"
    set_env_value "${env_file}" "NAMESPACE" "${NAMESPACE}"
    if [[ -n "${OVERRIDE_REPO}" ]]; then
        log "按参数设置代码仓库 GIT_REPO_URL=${OVERRIDE_REPO}"
        set_env_value "${env_file}" "GIT_REPO_URL" "${OVERRIDE_REPO}"
    fi
    if [[ -n "${OVERRIDE_BRANCH}" ]]; then
        log "按参数设置监控分支 WATCH_BRANCH=${OVERRIDE_BRANCH}"
        set_env_value "${env_file}" "WATCH_BRANCH" "${OVERRIDE_BRANCH}"
    fi
    if [[ -n "${OVERRIDE_TRIGGER}" ]]; then
        log "按参数设置触发模式 TRIGGER_MODE=${OVERRIDE_TRIGGER}"
        set_env_value "${env_file}" "TRIGGER_MODE" "${OVERRIDE_TRIGGER}"
    fi

    if [[ ! -f "${INSTALL_DIR}/deploy/release.env" ]]; then
        echo "APP_VERSION=latest" | ${SUDO} tee "${INSTALL_DIR}/deploy/release.env" >/dev/null
    fi
}

# ------------------------------------------------------------------------------
# Step 3: 加载、校验配置并自动补齐隔离标识与留空的随机强密码
# ------------------------------------------------------------------------------
load_and_validate_env() {
    local env_file="${INSTALL_DIR}/cicd.env"
    set -a
    # shellcheck disable=SC1090
    source "${env_file}"
    set +a

    # 校验 GIT_REPO_URL 是否已修改为真实仓库
    if [[ -z "${GIT_REPO_URL:-}" || "${GIT_REPO_URL}" == *"your-org"* || "${GIT_REPO_URL}" == *"CHANGE_ME"* ]]; then
        err "请先配置真实的代码仓库地址 GIT_REPO_URL！"
        err "方式一：编辑 ${env_file} 中的 GIT_REPO_URL 后重跑本脚本；"
        err "方式二：运行 sudo bash $0 --repo https://gitee.com/your-team/baosys.git"
        exit 1
    fi

    # 自动探测本机局域网 IP（如果 SERVER_HOST 留空）
    if [[ -z "${SERVER_HOST:-}" || "${SERVER_HOST}" == "CHANGE_ME" ]]; then
        local detected_ip
        detected_ip="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
        if [[ -z "${detected_ip}" ]]; then
            detected_ip="127.0.0.1"
            warn "未能自动探测本机 IP，暂设为 127.0.0.1，请按需修改 ${env_file} 中的 SERVER_HOST。"
        else
            log "自动探测到本机地址 SERVER_HOST=${detected_ip}"
        fi
        SERVER_HOST="${detected_ip}"
        set_env_value "${env_file}" "SERVER_HOST" "${SERVER_HOST}"
    fi

    # 校验 TRIGGER_MODE
    TRIGGER_MODE="${TRIGGER_MODE:-both}"
    case "${TRIGGER_MODE}" in
        both|webhook|poll) ;;
        *)
            err "TRIGGER_MODE 仅支持 both / webhook / poll，当前值: ${TRIGGER_MODE}"
            exit 1
            ;;
    esac

    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-$(basename "${INSTALL_DIR}")}")"
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"
    set_env_value "${env_file}" "NAMESPACE" "${NAMESPACE}"
    set_env_value "${env_file}" "IMAGE_PREFIX" "${IMAGE_PREFIX}"
    set_env_value "${env_file}" "DOCKER_NETWORK_NAME" "${DOCKER_NETWORK_NAME}"

    POLL_SCM_CRON="${POLL_SCM_CRON:-H/2 * * * *}"
    WATCH_BRANCH="${WATCH_BRANCH:-main}"
    JENKINS_PORT="${JENKINS_PORT:-20000}"
    APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
    BUNDLED_POSTGRES="${BUNDLED_POSTGRES:-true}"
    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
    SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}"

    # 自动为留空的密钥与密码生成随机强密码，并持久化到 cicd.env
    if [[ -z "${WEBHOOK_TOKEN:-}" || "${WEBHOOK_TOKEN}" == "CHANGE_ME" ]]; then
        WEBHOOK_TOKEN="$(generate_secret 32)"
        set_env_value "${env_file}" "WEBHOOK_TOKEN" "${WEBHOOK_TOKEN}"
        log "已自动生成随机 WEBHOOK_TOKEN 并写入 ${env_file}"
    fi
    if [[ -z "${JENKINS_ADMIN_PASSWORD:-}" || "${JENKINS_ADMIN_PASSWORD}" == "CHANGE_ME" ]]; then
        JENKINS_ADMIN_PASSWORD="$(generate_secret 20)"
        set_env_value "${env_file}" "JENKINS_ADMIN_PASSWORD" "${JENKINS_ADMIN_PASSWORD}"
        log "已自动生成随机 JENKINS_ADMIN_PASSWORD 并写入 ${env_file}"
    fi
    if [[ -z "${DB_PASSWORD:-}" || "${DB_PASSWORD}" == "CHANGE_ME" ]]; then
        DB_PASSWORD="$(generate_secret 24)"
        set_env_value "${env_file}" "DB_PASSWORD" "${DB_PASSWORD}"
        log "已自动生成随机 DB_PASSWORD 并写入 ${env_file}"
    fi
    if [[ -z "${DEFAULT_ADMIN_PASSWORD:-}" || "${DEFAULT_ADMIN_PASSWORD}" == "CHANGE_ME" ]]; then
        DEFAULT_ADMIN_PASSWORD="Bao$(generate_secret 16)!"
        set_env_value "${env_file}" "DEFAULT_ADMIN_PASSWORD" "${DEFAULT_ADMIN_PASSWORD}"
        log "已自动生成随机 DEFAULT_ADMIN_PASSWORD（>=12位）并写入 ${env_file}"
    fi

    # 若启用内置 PostgreSQL，确保 DB_HOST 指向 Compose 服务名
    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ -z "${DB_HOST:-}" || "${DB_HOST}" == "127.0.0.1" || "${DB_HOST}" == "localhost" ]]; then
            DB_HOST="baosys-postgres"
            set_env_value "${env_file}" "DB_HOST" "${DB_HOST}"
        fi
        DB_PORT="5432"
        set_env_value "${env_file}" "DB_PORT" "${DB_PORT}"
    fi

    # 设置权限（Jenkins 容器内置 UID:GID = 1000:1000）
    ${SUDO} chown -R 1000:1000 \
        "${INSTALL_DIR}/jenkins_home" \
        "${INSTALL_DIR}/cache" \
        "${INSTALL_DIR}/deploy" \
        "${INSTALL_DIR}/logs"
    ${SUDO} chown 1000:1000 "${env_file}"
    ${SUDO} chmod 640 "${env_file}"

    # 重新导出最终环境变量
    set -a
    # shellcheck disable=SC1090
    source "${env_file}"
    set +a
}

# ------------------------------------------------------------------------------
# Step 4: 生成持久化 RSA 签名密钥（仅首次生成，升级发版永久复用）
# ------------------------------------------------------------------------------
init_signing_key() {
    local key_file="${INSTALL_DIR}/data/keys/signing-jwks.json"
    if [[ -s "${key_file}" ]]; then
        log "检测到已有 JWT 签名密钥，复用: ${key_file}"
        return 0
    fi

    log "首次生成持久化 JWT 签名私钥: ${key_file}"
    ${SUDO} docker run --rm \
        -v "${INSTALL_DIR}/data/keys:/keys" \
        -v "${INSTALL_DIR}/scripts:/scripts:ro" \
        maven:3.9-eclipse-temurin-25 \
        java /scripts/GenerateSigningKey.java /keys/signing-jwks.json
    ${SUDO} chown 1000:1000 "${key_file}"
    ${SUDO} chmod 640 "${key_file}"
}

# ------------------------------------------------------------------------------
# Step 5: 创建独立 Docker 固定子网
# ------------------------------------------------------------------------------
init_docker_network() {
    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        log "Docker 网络 [${DOCKER_NETWORK_NAME}] 已存在。"
        return 0
    fi

    log "创建 Docker 隔离网络 [${DOCKER_NETWORK_NAME}] (子网: ${SUBNET_CIDR})..."
    if ${SUDO} docker network create --driver bridge --subnet "${SUBNET_CIDR}" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        return 0
    fi

    warn "子网 ${SUBNET_CIDR} 与宿主机现有网络冲突，自动探测可用子网..."
    for octet in $(seq 1 50); do
        local candidate_cidr="10.228.${octet}.0/24"
        local candidate_ip="10.228.${octet}.10"
        if ${SUDO} docker network create --driver bridge --subnet "${candidate_cidr}" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
            local escaped_ip="${candidate_ip//./\\.}"
            SUBNET_CIDR="${candidate_cidr}"
            NGINX_STATIC_IP="${candidate_ip}"
            GATEWAY_TRUSTED_PROXIES="${escaped_ip}"
            set_env_value "${INSTALL_DIR}/cicd.env" "SUBNET_CIDR" "${SUBNET_CIDR}"
            set_env_value "${INSTALL_DIR}/cicd.env" "NGINX_STATIC_IP" "${NGINX_STATIC_IP}"
            set_env_value "${INSTALL_DIR}/cicd.env" "GATEWAY_TRUSTED_PROXIES" "${GATEWAY_TRUSTED_PROXIES}"
            log "已自动分配并同步子网 ${SUBNET_CIDR}（Nginx 固定 IP: ${NGINX_STATIC_IP}）。"
            return 0
        fi
    done

    err "无法自动分配可用的 Docker 子网，请手动修改 ${INSTALL_DIR}/cicd.env 中的 SUBNET_CIDR 后重试。"
    exit 1
}

# ------------------------------------------------------------------------------
# Step 6: 启动内置 PostgreSQL 容器 或 检测/初始化外部 PostgreSQL 数据库
# ------------------------------------------------------------------------------
init_postgres_db() {
    if [[ "${SKIP_DB_INIT}" == "true" ]]; then
        log "已跳过数据库自动初始化 (--skip-db-init)。"
        return 0
    fi

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        log "启动内置隔离 PostgreSQL 17 容器 (命名空间: ${NAMESPACE}-app，数据目录: ${INSTALL_DIR}/data/postgres)..."
        ${SUDO} docker compose \
            --profile bundled-db \
            --env-file "${INSTALL_DIR}/cicd.env" \
            --env-file "${INSTALL_DIR}/deploy/release.env" \
            -f "${INSTALL_DIR}/deploy/docker-compose.app.yml" \
            up -d baosys-postgres

        local max_wait=60
        local elapsed=0
        while [[ ${elapsed} -lt ${max_wait} ]]; do
            if ${SUDO} docker compose \
                --profile bundled-db \
                --env-file "${INSTALL_DIR}/cicd.env" \
                --env-file "${INSTALL_DIR}/deploy/release.env" \
                -f "${INSTALL_DIR}/deploy/docker-compose.app.yml" \
                exec -T baosys-postgres pg_isready -U "${DB_USERNAME}" -d "${DB_NAME}" >/dev/null 2>&1; then
                log "内置 PostgreSQL 已就绪（库: ${DB_NAME}，表结构将由 Flyway 自动初始化）。"
                return 0
            fi
            sleep 2
            elapsed=$((elapsed + 2))
        done
        warn "内置 PostgreSQL 在 ${max_wait}s 内未报告就绪，请检查日志：docker compose -f ${INSTALL_DIR}/deploy/docker-compose.app.yml --env-file ${INSTALL_DIR}/cicd.env logs baosys-postgres"
        return 0
    fi

    if [[ -z "${DB_HOST:-}" || -z "${DB_NAME:-}" ]]; then
        warn "cicd.env 未配置 DB_HOST 或 DB_NAME，跳过外部建库。"
        return 0
    fi

    log "检查外部 PostgreSQL (${DB_HOST}:${DB_PORT}) 中的数据库 [${DB_NAME}]..."
    local pg_image=""
    for candidate in postgres:17-alpine postgres:16-alpine; do
        if ${SUDO} docker image inspect "${candidate}" >/dev/null 2>&1; then
            pg_image="${candidate}"
            break
        fi
    done
    if [[ -z "${pg_image}" ]]; then
        pg_image="postgres:17-alpine"
        ${SUDO} docker pull "${pg_image}" >/dev/null 2>&1 || true
    fi

    local exists
    exists="$(${SUDO} docker run --rm --network host \
        -e "PGPASSWORD=${DB_PASSWORD}" \
        "${pg_image}" \
        psql -h "${DB_HOST}" -p "${DB_PORT}" -U "${DB_USERNAME}" -d postgres -tAc \
        "SELECT 1 FROM pg_database WHERE datname='${DB_NAME}';" 2>/dev/null || true)"

    if [[ "${exists}" == "1" ]]; then
        log "外部数据库 [${DB_NAME}] 已存在，直接复用。"
    else
        log "创建外部专属数据库 [${DB_NAME}]..."
        if ${SUDO} docker run --rm --network host \
            -e "PGPASSWORD=${DB_PASSWORD}" \
            "${pg_image}" \
            psql -h "${DB_HOST}" -p "${DB_PORT}" -U "${DB_USERNAME}" -d postgres -c \
            "CREATE DATABASE \"${DB_NAME}\" ENCODING 'UTF8';" >/dev/null; then
            log "外部数据库 [${DB_NAME}] 创建成功（表结构将在 baosys-manager 首次启动时由 Flyway 自动初始化）。"
        else
            warn "自动连接并创建数据库 [${DB_NAME}] 失败，请手动确认 PostgreSQL 连通性并创建数据库 ${DB_NAME}。"
        fi
    fi
}

# ------------------------------------------------------------------------------
# Step 7: 构建并启动定制 Jenkins 容器
# ------------------------------------------------------------------------------
deploy_jenkins() {
    local docker_gid
    docker_gid="$(stat -c '%g' /var/run/docker.sock)"
    log "宿主机 docker.sock GID=${docker_gid}，开始构建并启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins)..."

    DOCKER_GID="${docker_gid}" ${SUDO:+${SUDO} -E} docker compose \
        --env-file "${INSTALL_DIR}/cicd.env" \
        -f "${INSTALL_DIR}/jenkins/docker-compose.jenkins.yml" \
        up -d --build --force-recreate

    log "等待 Jenkins 服务启动 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local max_wait=150
    local elapsed=0
    while [[ ${elapsed} -lt ${max_wait} ]]; do
        local code
        code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${JENKINS_PORT}/login" || true)"
        if [[ "${code}" == "200" ]]; then
            log "Jenkins 已就绪！（耗时 ${elapsed}s）"
            return 0
        fi
        sleep 3
        elapsed=$((elapsed + 3))
    done

    err "Jenkins 在 ${max_wait}s 内未就绪，请检查日志：docker compose --env-file ${INSTALL_DIR}/cicd.env -f ${INSTALL_DIR}/jenkins/docker-compose.jenkins.yml logs --tail 100"
    exit 1
}

# ------------------------------------------------------------------------------
# Step 8: 输出部署摘要
# ------------------------------------------------------------------------------
print_summary() {
    cat <<EOF

================================================================================
  BaoSys 单机 CI/CD 与运行环境部署完成！
================================================================================
  0. 实例隔离信息 :
     安装目录         : ${INSTALL_DIR}
     Docker 命名空间  : ${NAMESPACE}-jenkins / ${NAMESPACE}-app
     Docker 网络      : ${DOCKER_NETWORK_NAME} (${SUBNET_CIDR}, Nginx IP: ${NGINX_STATIC_IP})
     本地镜像前缀     : ${IMAGE_PREFIX}-*

  1. Jenkins 访问地址 : http://${SERVER_HOST}:${JENKINS_PORT}
     管理员账号       : ${JENKINS_ADMIN_USER}
     管理员密码       : ${JENKINS_ADMIN_PASSWORD}
     主构建流水线     : baosys-deploy（已通过 JCasC 自动创建）
     轮询检测任务     : baosys-branch-poller（TRIGGER_MODE=${TRIGGER_MODE}）

  2. 代码仓库与分支监控配置 :
     仓库地址         : ${GIT_REPO_URL}
     当前监控分支     : ${WATCH_BRANCH}
     触发模式         : ${TRIGGER_MODE}（轮询周期: ${POLL_SCM_CRON}）
     配置文件路径     : ${INSTALL_DIR}/cicd.env
     快捷切换分支     : sudo bash ${INSTALL_DIR}/switch-branch.sh <新分支名>

  3. 推送触发 Webhook 配置（TRIGGER_MODE 为 webhook 或 both 时可用，支持 Gitea/Gitee/GitHub/GitLab）:
     目标 URL         : http://${SERVER_HOST}:${JENKINS_PORT}/generic-webhook-trigger/invoke?token=${WEBHOOK_TOKEN}
     HTTP 方法        : POST
     内容类型         : application/json
     触发事件         : 推送事件 (Push)
     提示             : 若服务器无公网 IP，无需配置 Webhook，定时轮询会自动发现分支变更并部署。

  4. 应用部署后统一访问入口（Nginx 路由）:
     Manager 管理端   : http://${SERVER_HOST}:${APP_HTTP_PORT}/baosys-manager/
     初始管理员账号   : ${DEFAULT_ADMIN_USERNAME} / ${DEFAULT_ADMIN_PASSWORD}
     数据库模式       : BUNDLED_POSTGRES=${BUNDLED_POSTGRES} (${DB_HOST}:${DB_PORT}/${DB_NAME}, schema: ${MANAGER_DB_SCHEMA})
     子系统路由目录   : ${INSTALL_DIR}/deploy/nginx/subsystems/
================================================================================
EOF
}

main() {
    pre_read_bootstrap_vars
    check_self_overwrite
    confirm_existing_install_dir
    check_ports
    ensure_docker
    init_directories_and_files
    load_and_validate_env
    init_signing_key
    init_docker_network
    init_postgres_db
    deploy_jenkins
    print_summary
}

main "$@"
