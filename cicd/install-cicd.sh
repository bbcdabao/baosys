#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD + 运行环境一键部署脚本（支持同机多套目录命名空间隔离）
# ==============================================================================
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
INSTALL_DIR="${INSTALL_DIR:-/opt/baosys-cicd}"
OVERRIDE_INSTALL_DIR="" OVERRIDE_REPO="" OVERRIDE_BRANCH="" OVERRIDE_TRIGGER=""
SKIP_DB_INIT="false" AUTO_CONFIRM="false"

usage() {
    cat <<'EOF'
BaoSys 单机 CI/CD + 运行环境一键部署脚本（支持同机多套目录命名空间隔离）
用法：
  bash install-cicd.sh [--install-dir <安装目录>] [--repo <仓库地址>] [--branch <分支名>]
                       [--trigger <both|webhook|poll>] [--skip-db-init] [-y|--yes]
说明：
  运行前必须先在脚本同目录准备好 cicd.env（可从 cicd.env.example 复制），安装时将同步覆盖至 <INSTALL_DIR>/cicd.env。
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --install-dir)  OVERRIDE_INSTALL_DIR="${2:?--install-dir 需要指定安装目录}"; shift 2 ;;
        --repo)         OVERRIDE_REPO="${2:?--repo 需要指定 Git 仓库地址}"; shift 2 ;;
        --branch)       OVERRIDE_BRANCH="${2:?--branch 需要指定分支名}"; shift 2 ;;
        --trigger)      OVERRIDE_TRIGGER="${2:?--trigger 需要指定 both / webhook / poll}"; shift 2 ;;
        --skip-db-init) SKIP_DB_INIT="true"; shift ;;
        -y|--yes)       AUTO_CONFIRM="true"; shift ;;
        -h|--help)      usage; exit 0 ;;
        *)              echo "[ERROR] 未知参数: $1" >&2; exit 1 ;;
    esac
done

log()  { echo -e "\033[1;32m[BAOSYS-CICD]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[1;31m[ERROR]\033[0m $*" >&2; }

SUDO=""
if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    if ! command -v sudo >/dev/null 2>&1; then
        err "当前非 root 用户且未安装 sudo，请使用 root 运行本脚本。"
        exit 1
    fi
    SUDO="sudo"
fi

# ------------------------------------------------------------------------------
# 通用工具函数
# ------------------------------------------------------------------------------
set_env_value() {
    local file="$1" key="$2" val="$3" escaped
    escaped="$(printf '%s' "${val}" | sed 's/[&|\\]/\\&/g')"
    if ${SUDO} grep -q "^${key}=" "${file}"; then
        ${SUDO} sed -i "s|^${key}=.*|${key}=${escaped}|" "${file}"
    else
        printf '%s=%s\n' "${key}" "${val}" | ${SUDO} tee -a "${file}" >/dev/null
    fi
}

read_env_value() {
    local val
    val="$(grep -E "^${2}=" "$1" 2>/dev/null | tail -n 1 | cut -d'=' -f2- | tr -d '\r' || true)"
    if [[ "${val}" =~ ^\"(.*)\"$ ]]; then
        val="${BASH_REMATCH[1]}"
    elif [[ "${val}" =~ ^\'(.*)\'$ ]]; then
        val="${BASH_REMATCH[1]}"
    fi
    printf '%s' "${val}"
}

load_env_file() {
    local file="$1" line key val
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line%$'\r'}"
        if [[ "${line}" =~ ^[[:space:]]*(#|$) ]]; then
            continue
        fi
        if [[ "${line}" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            key="${BASH_REMATCH[2]}"
            val="${BASH_REMATCH[3]}"
            if [[ "${val}" =~ ^\"(.*)\"$ ]]; then
                val="${BASH_REMATCH[1]}"
            elif [[ "${val}" =~ ^\'(.*)\'$ ]]; then
                val="${BASH_REMATCH[1]}"
            fi
            export "${key}=${val}"
        fi
    done < <(if [[ -r "${file}" ]]; then cat "${file}"; else ${SUDO} cat "${file}"; fi)
}

generate_secret() {
    local len="${1:-24}"
    (
        set +o pipefail
        if command -v openssl >/dev/null 2>&1; then
            openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | head -c "${len}"
        else
            LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c "${len}"
        fi
    )
}

ensure_secret() {
    local file="$1" key="$2" len="$3" prefix="${4:-}" suffix="${5:-}"
    local cur="${!key:-}"
    if [[ -z "${cur}" || "${cur}" == "CHANGE_ME" ]]; then
        cur="${prefix}$(generate_secret "${len}")${suffix}"
        printf -v "${key}" '%s' "${cur}"
        set_env_value "${file}" "${key}" "${cur}"
        log "已自动生成随机 ${key} 并写入 ${file}"
    fi
}

normalize_dir() {
    local p="${1%/}"
    printf '%s' "${p:-/}"
}

sanitize_namespace() {
    printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9_-]+/-/g; s/^[^a-z0-9]+//; s/[-_]+$//'
}

pkg_install() {
    if command -v apt-get >/dev/null 2>&1; then
        ${SUDO} apt-get update -y && ${SUDO} apt-get install -y "$@"
    elif command -v dnf >/dev/null 2>&1; then
        ${SUDO} dnf install -y "$@"
    elif command -v yum >/dev/null 2>&1; then
        ${SUDO} yum install -y "$@"
    else
        return 1
    fi
}

compose_app() {
    ${SUDO} docker compose \
        --env-file "${INSTALL_DIR}/cicd.env" \
        --env-file "${INSTALL_DIR}/deploy/release.env" \
        -f "${INSTALL_DIR}/deploy/docker-compose.app.yml" \
        "$@"
}

# ------------------------------------------------------------------------------
# Step 0: 预读配置与前置安全拦截（防自覆盖、已有目录确认、端口冲突检测）
# ------------------------------------------------------------------------------
is_port_listening() {
    local port="$1"
    if command -v ss >/dev/null 2>&1; then
        ss -H -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$"
    elif command -v netstat >/dev/null 2>&1; then
        netstat -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$"
    elif command -v lsof >/dev/null 2>&1; then
        lsof -nP -iTCP:"${port}" -sTCP:LISTEN >/dev/null 2>&1
    else
        return 1
    fi
}

check_port_available() {
    local port="$1" label="$2" project="$3"
    if ! is_port_listening "${port}"; then
        return 0
    fi
    if command -v docker >/dev/null 2>&1 \
        && ${SUDO} docker ps --filter "label=com.docker.compose.project=${project}" --format '{{.Ports}}' 2>/dev/null | grep -qE ":${port}->"; then
        warn "端口 ${port} (${label}) 正由当前实例 [${project}] 占用，更新时将自动重建。"
        return 0
    fi
    err "端口 ${port} (${label}) 已被其他进程占用，安装已中止！请先释放端口或在 cicd.env 中修改 ${label}。"
    exit 1
}

precheck() {
    local src_env="${SCRIPT_DIR}/cicd.env"
    if [[ ! -f "${src_env}" ]]; then
        err "未找到配置文件: ${src_env}。请先复制模板并修改配置：cp ${SCRIPT_DIR}/cicd.env.example ${src_env}"
        exit 1
    fi

    local env_dir="" env_cn="" env_jport="" env_aport="" env_ns=""
    env_dir="$(read_env_value "${src_env}" "INSTALL_DIR")"
    env_cn="$(read_env_value "${src_env}" "USE_CN_MIRRORS")"
    env_jport="$(read_env_value "${src_env}" "JENKINS_PORT")"
    env_aport="$(read_env_value "${src_env}" "APP_HTTP_PORT")"
    env_ns="$(read_env_value "${src_env}" "NAMESPACE")"

    INSTALL_DIR="$(normalize_dir "${OVERRIDE_INSTALL_DIR:-${env_dir:-${INSTALL_DIR}}}")"
    USE_CN_MIRRORS="${env_cn:-${USE_CN_MIRRORS:-true}}"
    JENKINS_PORT="${JENKINS_PORT:-${env_jport:-20000}}"
    APP_HTTP_PORT="${APP_HTTP_PORT:-${env_aport:-8080}}"
    NAMESPACE="$(sanitize_namespace "${env_ns:-$(basename "${INSTALL_DIR}")}")"

    if [[ -z "${NAMESPACE}" ]]; then
        err "无法从安装目录 [${INSTALL_DIR}] 推导合法的 Docker 命名空间，请使用英文/数字目录名（如 /opt/baosys-dev）。"
        exit 1
    fi
    log "目标安装目录: ${INSTALL_DIR} | Docker 命名空间: ${NAMESPACE}"

    # 1. 防自覆盖
    if [[ "$(normalize_dir "${SCRIPT_DIR}")" == "${INSTALL_DIR}" ]]; then
        err "安装源目录 (${SCRIPT_DIR}) 与目标安装目录 (${INSTALL_DIR}) 相同！请换用临时目录或通过 --install-dir 指定不同目标目录。"
        exit 1
    fi

    # 2. 已有非空目录二次确认
    if [[ -d "${INSTALL_DIR}" ]] && [[ -n "$(${SUDO} ls -A "${INSTALL_DIR}" 2>/dev/null || true)" ]]; then
        warn "目标目录已存在且非空：${INSTALL_DIR}（继续将更新模板与流水线，并用 ${SCRIPT_DIR}/cicd.env 覆盖配置文件，保留密钥与数据目录）"
        if [[ "${AUTO_CONFIRM}" == "true" ]]; then
            warn "已指定 -y/--yes，跳过交互确认并继续安装。"
        elif [[ ! -t 0 ]]; then
            err "非交互终端且目录已存在，已中止以防误覆盖（确认继续请传入 -y/--yes）。"
            exit 1
        else
            local answer=""
            read -r -p "确认继续在现有目录 [${INSTALL_DIR}] 上执行安装/更新吗？[y/N]: " answer
            if [[ ! "${answer}" =~ ^[Yy](es|ES)?$ ]]; then
                err "用户已取消安装，未对系统做任何改动。"
                exit 1
            fi
        fi
    fi

    # 3. 前置端口占用检测（放行当前实例自身占用的端口，支持平滑更新）
    if [[ "${JENKINS_PORT}" == "${APP_HTTP_PORT}" ]]; then
        err "JENKINS_PORT (${JENKINS_PORT}) 与 APP_HTTP_PORT (${APP_HTTP_PORT}) 不能相同。"
        exit 1
    fi
    check_port_available "${JENKINS_PORT}" "JENKINS_PORT" "${NAMESPACE}-jenkins"
    check_port_available "${APP_HTTP_PORT}" "APP_HTTP_PORT" "${NAMESPACE}-app"
    log "前置端口检测通过：JENKINS_PORT=${JENKINS_PORT}, APP_HTTP_PORT=${APP_HTTP_PORT}。"
}

# ------------------------------------------------------------------------------
# Step 1: 检测并自动安装 Docker & Docker Compose v2
# ------------------------------------------------------------------------------
ensure_docker() {
    if ! command -v docker >/dev/null 2>&1; then
        log "未检测到 Docker，使用官方脚本自动安装 Docker CE 与 Docker Compose 插件..."
        if ! command -v curl >/dev/null 2>&1; then
            pkg_install curl || { err "未检测到 curl 且无法自动安装，请手动安装后重试。"; exit 1; }
        fi

        if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
            curl -fsSL https://get.docker.com | ${SUDO} sh -s -- --mirror Aliyun
        else
            curl -fsSL https://get.docker.com | ${SUDO} sh
        fi

        if [[ ! -f /etc/docker/daemon.json ]]; then
            ${SUDO} mkdir -p /etc/docker
            local mirror_line=""
            if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
                mirror_line='  "registry-mirrors": ["https://docker.m.daocloud.io"],'
            fi
            printf '{\n%s\n  "log-driver": "json-file",\n  "log-opts": {\n    "max-size": "50m",\n    "max-file": "3"\n  }\n}\n' "${mirror_line}" \
                | sed '/^$/d' | ${SUDO} tee /etc/docker/daemon.json >/dev/null
            log "已写入默认 Docker 配置 /etc/docker/daemon.json。"
        fi

        ${SUDO} systemctl enable --now docker
        local target_user="${SUDO_USER:-${USER:-}}"
        if [[ -n "${target_user}" && "${target_user}" != "root" ]]; then
            ${SUDO} usermod -aG docker "${target_user}" || true
        fi
        log "Docker 安装并启动完成。"
    else
        log "检测到已安装 Docker: $(docker --version)"
    fi

    if ! ${SUDO} docker info >/dev/null 2>&1; then
        log "Docker 服务未运行，尝试启动..."
        ${SUDO} systemctl enable --now docker
    fi

    if ! ${SUDO} docker compose version >/dev/null 2>&1; then
        warn "未检测到 docker compose v2 插件，尝试自动补装..."
        pkg_install docker-compose-plugin || { err "无法自动安装 docker-compose-plugin，请手动安装后重试。"; exit 1; }
    fi
    log "Docker Compose 版本: $(${SUDO} docker compose version)"
}

# ------------------------------------------------------------------------------
# Step 2: 初始化目录、模板与配置文件
# ------------------------------------------------------------------------------
init_files() {
    log "初始化部署目录: ${INSTALL_DIR}"
    ${SUDO} mkdir -p \
        "${INSTALL_DIR}"/{jenkins,jenkins_home,pipeline,scripts} \
        "${INSTALL_DIR}"/cache/{m2,npm} \
        "${INSTALL_DIR}"/deploy/nginx/{conf.d,subsystems} \
        "${INSTALL_DIR}"/data/{keys,postgres} \
        "${INSTALL_DIR}"/logs/{baosys-manager,baosys-manager-web,baosys-ai,baosys-ai-web,nginx}

    local dir
    for dir in jenkins deploy/nginx pipeline scripts; do
        ${SUDO} cp -rf "${SCRIPT_DIR}/${dir}/." "${INSTALL_DIR}/${dir}/"
    done
    ${SUDO} cp -f "${SCRIPT_DIR}/deploy/docker-compose.app.yml" "${INSTALL_DIR}/deploy/"

    local env_file="${INSTALL_DIR}/cicd.env"
    ${SUDO} cp -f "${SCRIPT_DIR}/cicd.env" "${env_file}"
    log "已同步配置文件: ${SCRIPT_DIR}/cicd.env -> ${env_file}"

    ${SUDO} find "${INSTALL_DIR}/jenkins" "${INSTALL_DIR}/deploy" "${INSTALL_DIR}/pipeline" "${INSTALL_DIR}/scripts" \
        -type f -exec sed -i 's/\r$//' {} +
    ${SUDO} sed -i 's/\r$//' "${env_file}"

    set_env_value "${env_file}" "INSTALL_DIR" "${INSTALL_DIR}"
    set_env_value "${env_file}" "NAMESPACE" "${NAMESPACE}"
    local kv key val
    for kv in "GIT_REPO_URL=${OVERRIDE_REPO}" "WATCH_BRANCH=${OVERRIDE_BRANCH}" "TRIGGER_MODE=${OVERRIDE_TRIGGER}"; do
        key="${kv%%=*}"; val="${kv#*=}"
        if [[ -n "${val}" ]]; then
            log "按参数设置 ${key}=${val}"
            set_env_value "${env_file}" "${key}" "${val}"
        fi
    done

    if [[ ! -f "${INSTALL_DIR}/deploy/release.env" ]]; then
        echo "APP_VERSION=latest" | ${SUDO} tee "${INSTALL_DIR}/deploy/release.env" >/dev/null
    fi
}

# ------------------------------------------------------------------------------
# Step 3: 加载校验配置、补齐随机强密码与目录权限
# ------------------------------------------------------------------------------
load_and_validate_env() {
    local env_file="${INSTALL_DIR}/cicd.env"
    load_env_file "${env_file}"

    if [[ -z "${GIT_REPO_URL:-}" || "${GIT_REPO_URL}" == *"your-org"* || "${GIT_REPO_URL}" == *"CHANGE_ME"* ]]; then
        err "请先配置真实的代码仓库地址 GIT_REPO_URL（编辑 ${env_file} 或传入 --repo <仓库地址>）。"
        exit 1
    fi

    if [[ -z "${SERVER_HOST:-}" || "${SERVER_HOST}" == "CHANGE_ME" ]]; then
        SERVER_HOST="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
        if [[ -z "${SERVER_HOST}" ]]; then
            SERVER_HOST="127.0.0.1"
            warn "未能自动探测本机 IP，暂设为 127.0.0.1，请按需修改 ${env_file} 中的 SERVER_HOST。"
        else
            log "自动探测到本机地址 SERVER_HOST=${SERVER_HOST}"
        fi
        set_env_value "${env_file}" "SERVER_HOST" "${SERVER_HOST}"
    fi

    TRIGGER_MODE="${TRIGGER_MODE:-both}"
    if [[ ! "${TRIGGER_MODE}" =~ ^(both|webhook|poll)$ ]]; then
        err "TRIGGER_MODE 仅支持 both / webhook / poll，当前值: ${TRIGGER_MODE}"
        exit 1
    fi

    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-$(basename "${INSTALL_DIR}")}")"
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"
    set_env_value "${env_file}" "NAMESPACE" "${NAMESPACE}"
    set_env_value "${env_file}" "IMAGE_PREFIX" "${IMAGE_PREFIX}"
    set_env_value "${env_file}" "DOCKER_NETWORK_NAME" "${DOCKER_NETWORK_NAME}"

    POLL_SCM_CRON="${POLL_SCM_CRON:-H/30 * * * *}"
    WATCH_BRANCH="${WATCH_BRANCH:-main}"
    JENKINS_PORT="${JENKINS_PORT:-20000}"
    APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
    BUNDLED_POSTGRES="${BUNDLED_POSTGRES:-true}"
    ENABLE_AI="${ENABLE_AI:-false}"
    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
    SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}"

    ensure_secret "${env_file}" "WEBHOOK_TOKEN" 32
    ensure_secret "${env_file}" "JENKINS_ADMIN_PASSWORD" 20
    ensure_secret "${env_file}" "DB_PASSWORD" 24
    ensure_secret "${env_file}" "DEFAULT_ADMIN_PASSWORD" 16 "Bao" "!"

    if [[ "${ENABLE_AI}" == "true" ]]; then
        if [[ -z "${AI_CRYPTO_MASTER_KEY:-}" ]]; then
            AI_CRYPTO_MASTER_KEY="$(openssl rand -base64 32 2>/dev/null || head -c 32 /dev/urandom | base64 | tr -d '\n')"
            set_env_value "${env_file}" "AI_CRYPTO_MASTER_KEY" "${AI_CRYPTO_MASTER_KEY}"
            log "已自动生成 AI 模型密钥加密主密钥 AI_CRYPTO_MASTER_KEY"
        fi
        ensure_secret "${env_file}" "AI_RUNTIME_INTERNAL_TOKEN" 40
        ${SUDO} mkdir -p "${INSTALL_DIR}/data/ai-kb"
        ${SUDO} cp -f \
            "${INSTALL_DIR}/deploy/nginx/subsystems/20-baosys-ai.conf.disabled" \
            "${INSTALL_DIR}/deploy/nginx/subsystems/20-baosys-ai.conf"
    else
        ${SUDO} rm -f "${INSTALL_DIR}/deploy/nginx/subsystems/20-baosys-ai.conf"
    fi

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ -z "${DB_HOST:-}" || "${DB_HOST}" == "127.0.0.1" || "${DB_HOST}" == "localhost" ]]; then
            DB_HOST="baosys-postgres"
            set_env_value "${env_file}" "DB_HOST" "${DB_HOST}"
        fi
        DB_PORT="5432"
        set_env_value "${env_file}" "DB_PORT" "${DB_PORT}"
    fi

    ${SUDO} chown -R 1000:1000 "${INSTALL_DIR}"/{jenkins_home,cache,deploy,logs}
    ${SUDO} chown 1000:1000 "${env_file}"
    ${SUDO} chmod 640 "${env_file}"

    load_env_file "${env_file}"
}

# ------------------------------------------------------------------------------
# Step 4: 生成持久化 RSA 签名密钥（已存在则复用）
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
# Step 5: 创建独立 Docker 固定子网（冲突时自动顺延分配）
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
    local octet cidr ip
    for octet in {1..50}; do
        cidr="10.228.${octet}.0/24"
        ip="10.228.${octet}.10"
        if ${SUDO} docker network create --driver bridge --subnet "${cidr}" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
            SUBNET_CIDR="${cidr}"
            NGINX_STATIC_IP="${ip}"
            GATEWAY_TRUSTED_PROXIES="${ip//./\\.}"
            set_env_value "${INSTALL_DIR}/cicd.env" "SUBNET_CIDR" "${SUBNET_CIDR}"
            set_env_value "${INSTALL_DIR}/cicd.env" "NGINX_STATIC_IP" "${NGINX_STATIC_IP}"
            set_env_value "${INSTALL_DIR}/cicd.env" "GATEWAY_TRUSTED_PROXIES" "${GATEWAY_TRUSTED_PROXIES}"
            ${SUDO} chown 1000:1000 "${INSTALL_DIR}/cicd.env"
            ${SUDO} chmod 640 "${INSTALL_DIR}/cicd.env"
            log "已自动分配并同步子网 ${SUBNET_CIDR}（Nginx 固定 IP: ${NGINX_STATIC_IP}）。"
            return 0
        fi
    done

    err "无法自动分配可用的 Docker 子网，请手动修改 ${INSTALL_DIR}/cicd.env 中的 SUBNET_CIDR 后重试。"
    exit 1
}

# ------------------------------------------------------------------------------
# Step 6: 启动内置 PostgreSQL 或 初始化外部 PostgreSQL 数据库
# ------------------------------------------------------------------------------
init_postgres_db() {
    if [[ "${SKIP_DB_INIT}" == "true" ]]; then
        log "已跳过数据库自动初始化 (--skip-db-init)。"
        return 0
    fi

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        log "启动内置隔离 PostgreSQL 17 容器 (命名空间: ${NAMESPACE}-app，数据目录: ${INSTALL_DIR}/data/postgres)..."
        if compose_app --profile bundled-db up -d --wait baosys-postgres; then
            log "内置 PostgreSQL 已就绪（库: ${DB_NAME}，表结构将由 Flyway 自动初始化）。"
        else
            warn "内置 PostgreSQL 未在超时内报告就绪，请检查日志：docker compose --env-file ${INSTALL_DIR}/cicd.env -f ${INSTALL_DIR}/deploy/docker-compose.app.yml logs baosys-postgres"
        fi
        return 0
    fi

    if [[ -z "${DB_HOST:-}" || -z "${DB_NAME:-}" ]]; then
        warn "cicd.env 未配置 DB_HOST 或 DB_NAME，跳过外部建库。"
        return 0
    fi

    log "检查外部 PostgreSQL (${DB_HOST}:${DB_PORT}) 中的数据库 [${DB_NAME}]..."
    local pg_image="postgres:17-alpine"
    if ! ${SUDO} docker image inspect "${pg_image}" >/dev/null 2>&1 \
        && ${SUDO} docker image inspect "postgres:16-alpine" >/dev/null 2>&1; then
        pg_image="postgres:16-alpine"
    fi

    local psql_cmd=(${SUDO} docker run --rm --network host -e "PGPASSWORD=${DB_PASSWORD}" "${pg_image}" \
        psql -h "${DB_HOST}" -p "${DB_PORT}" -U "${DB_USERNAME}" -d postgres)
    local exists
    exists="$("${psql_cmd[@]}" -tAc "SELECT 1 FROM pg_database WHERE datname='${DB_NAME}';" 2>/dev/null || true)"

    if [[ "${exists}" == "1" ]]; then
        log "外部数据库 [${DB_NAME}] 已存在，直接复用。"
    elif "${psql_cmd[@]}" -c "CREATE DATABASE \"${DB_NAME}\" ENCODING 'UTF8';" >/dev/null; then
        log "外部数据库 [${DB_NAME}] 创建成功（表结构将由 Flyway 自动初始化）。"
    else
        warn "自动连接并创建数据库 [${DB_NAME}] 失败，请手动确认 PostgreSQL 连通性并创建数据库 ${DB_NAME}。"
    fi
}

# ------------------------------------------------------------------------------
# Step 7: 构建并启动定制 Jenkins 容器
# ------------------------------------------------------------------------------
deploy_jenkins() {
    local docker_gid
    docker_gid="$(stat -c '%g' /var/run/docker.sock)"
    log "宿主机 docker.sock GID=${docker_gid}，开始构建并启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins)..."

    ${SUDO} env DOCKER_GID="${docker_gid}" docker compose \
        --env-file "${INSTALL_DIR}/cicd.env" \
        -f "${INSTALL_DIR}/jenkins/docker-compose.jenkins.yml" \
        up -d --build --force-recreate

    log "等待 Jenkins 服务启动 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local elapsed=0 max_wait=150 code=""
    while [[ ${elapsed} -lt ${max_wait} ]]; do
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
     流水线 / 轮询器  : baosys-deploy / baosys-branch-poller（TRIGGER_MODE=${TRIGGER_MODE}）

  2. 代码仓库与分支监控 :
     仓库地址 / 分支  : ${GIT_REPO_URL} (${WATCH_BRANCH})
     触发模式 / 周期  : ${TRIGGER_MODE}（轮询: ${POLL_SCM_CRON}）
     配置文件         : ${INSTALL_DIR}/cicd.env
     切换仓库 / 分支  : 获取目标分支的 cicd/ 目录后重新执行 install-cicd.sh --install-dir ${INSTALL_DIR} --repo <新仓库> --branch <新分支>

  3. Webhook 推送触发（TRIGGER_MODE 为 webhook 或 both 时可用，支持 Gitea/Gitee/GitHub/GitLab）:
     目标 URL         : http://${SERVER_HOST}:${JENKINS_PORT}/generic-webhook-trigger/invoke?token=${WEBHOOK_TOKEN}
     方法 / 类型      : POST | application/json | 触发事件: Push
     提示             : 无公网 IP 时无需配置 Webhook，定时轮询会自动触发。

  4. 应用统一访问入口（Nginx 路由）:
     Manager 管理端   : http://${SERVER_HOST}:${APP_HTTP_PORT}/baosys-manager/
     初始管理员账号   : ${DEFAULT_ADMIN_USERNAME} / ${DEFAULT_ADMIN_PASSWORD}
     数据库           : BUNDLED_POSTGRES=${BUNDLED_POSTGRES} (${DB_HOST}:${DB_PORT}/${DB_NAME}, schema: ${MANAGER_DB_SCHEMA})
     子系统路由目录   : ${INSTALL_DIR}/deploy/nginx/subsystems/
================================================================================
EOF
}

main() {
    precheck
    ensure_docker
    init_files
    load_and_validate_env
    init_signing_key
    init_docker_network
    init_postgres_db
    deploy_jenkins
    print_summary
}

main "$@"
