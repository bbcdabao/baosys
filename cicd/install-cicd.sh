#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD 与运行环境一键部署 / 更新脚本（单文件精简版）
# 运维方式：直接编辑同目录 cicd.env，然后无参执行 sudo bash install-cicd.sh
# ==============================================================================
set -Eeuo pipefail

CICD_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
DEFAULT_REPO_ROOT="$(cd -- "${CICD_DIR}/.." && pwd -P)"
RUNTIME_DIR="${CICD_DIR}/runtime"
ENV_FILE="${CICD_DIR}/cicd.env"

HAS_LOCAL_SOURCE="false"
INITIAL_BUILD_STATUS="未触发"
INITIAL_BUILD_URL=""

log()  { echo -e "\033[1;32m[BAOSYS-CICD]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[1;31m[ERROR]\033[0m $*" >&2; }

# 仅保留 -h/--help，不接收任何配置类命令行参数（所有配置均在 cicd.env 统一维护）
if [[ $# -gt 0 ]]; then
    case "$1" in
        -h|--help)
            cat <<'EOF'
BaoSys 单机 CI/CD 与运行环境一键部署 / 更新脚本

用法：
  1. 复制并修改配置文件：cp cicd/cicd.env.example cicd/cicd.env && vi cicd/cicd.env
  2. 直接运行（无需任何参数）：sudo bash cicd/install-cicd.sh
  3. 后续修改任何配置（分支、端口、源码模式、数据库暴露等），编辑 cicd/cicd.env 后重跑本脚本即可。
EOF
            exit 0
            ;;
        *)
            err "本脚本不使用命令行参数（收到: $*）。请直接编辑 ${ENV_FILE} 后无参执行：sudo bash $0"
            exit 1
            ;;
    esac
fi

SUDO=""
if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    command -v sudo >/dev/null 2>&1 || { err "当前非 root 用户且未安装 sudo，请使用 root 运行本脚本。"; exit 1; }
    SUDO="sudo"
fi

# ==============================================================================
# 基础通用工具函数（仅保留多处复用的核心小工具）
# ==============================================================================
cat_file() { if [[ -r "$1" ]]; then cat "$1"; else ${SUDO} cat "$1"; fi; }

load_env_file() {
    local file="$1" line key val
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line%$'\r'}"
        if [[ "${line}" =~ ^[[:space:]]*(#|$) ]]; then continue; fi
        if [[ "${line}" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            key="${BASH_REMATCH[2]}"
            val="${BASH_REMATCH[3]}"
            if [[ "${val}" =~ ^\"(.*)\"$ || "${val}" =~ ^\'(.*)\'$ ]]; then val="${BASH_REMATCH[1]}"; fi
            export "${key}=${val}"
        fi
    done < <(cat_file "${file}")
}

set_env_value() {
    local file="$1" key="$2" val="$3" escaped
    escaped="$(printf '%s' "${val}" | sed 's/[&|\\]/\\&/g')"
    if ${SUDO} grep -q "^${key}=" "${file}"; then
        ${SUDO} sed -i "s|^${key}=.*|${key}=${escaped}|" "${file}"
    else
        printf '%s=%s\n' "${key}" "${val}" | ${SUDO} tee -a "${file}" >/dev/null
    fi
}

sync_env_keys() {
    local file="$1" key; shift
    for key in "$@"; do set_env_value "${file}" "${key}" "${!key:-}"; done
    ${SUDO} chown 1000:1000 "${file}"
    ${SUDO} chmod 640 "${file}"
}

ensure_secret() {
    local file="$1" key="$2" len="$3" prefix="${4:-}" suffix="${5:-}" cur="${!2:-}"
    if [[ -z "${cur}" || "${cur}" == "CHANGE_ME" ]]; then
        cur="${prefix}$(set +o pipefail; if command -v openssl >/dev/null 2>&1; then openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | head -c "${len}"; else LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c "${len}"; fi)${suffix}"
        printf -v "${key}" '%s' "${cur}"
        export "${key}"
        set_env_value "${file}" "${key}" "${cur}"
        log "已自动生成随机 ${key} 并写入 ${file}"
    fi
}

sanitize_namespace() {
    printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9_-]+/-/g; s/^[^a-z0-9]+//; s/[-_]+$//'
}

require_enum() {
    local name="$1" allowed="$2" val="${!1:-}"
    if [[ ! "${val}" =~ ^(${allowed})$ ]]; then
        err "${name} 仅支持 ${allowed//|/ / }，当前值: ${val}"
        exit 1
    fi
}

validate_port() {
    if [[ ! "$1" =~ ^[0-9]+$ ]] || (( $1 < 1 || $1 > 65535 )); then
        err "$2 必须是 1~65535 之间的整数端口，当前值: $1"
        exit 1
    fi
}

check_port_available() {
    local port="$1" label="$2" project="$3" listening="false"
    if command -v ss >/dev/null 2>&1; then
        if ss -tln 2>/dev/null | awk 'NR>1 {print $4}' | grep -qE "(^|:)${port}$"; then listening="true"; fi
    elif command -v netstat >/dev/null 2>&1; then
        if netstat -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$"; then listening="true"; fi
    elif command -v lsof >/dev/null 2>&1; then
        if lsof -nP -iTCP:"${port}" -sTCP:LISTEN >/dev/null 2>&1; then listening="true"; fi
    fi
    if [[ "${listening}" != "true" ]]; then return 0; fi

    if command -v docker >/dev/null 2>&1 \
        && ${SUDO} docker ps --filter "label=com.docker.compose.project=${project}" --format '{{.Ports}}' 2>/dev/null | grep -qE ":${port}->"; then
        warn "端口 ${port} (${label}) 正由当前实例 [${project}] 占用，更新时将自动重建。"
        return 0
    fi
    err "端口 ${port} (${label}) 已被其他进程占用，安装已中止！请释放端口或在 ${ENV_FILE} 中修改 ${label}。"
    exit 1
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

docker_service_ctl() {
    local action="$1"
    if command -v systemctl >/dev/null 2>&1 && [[ -d /run/systemd/system ]]; then
        if [[ "${action}" == "restart" ]]; then ${SUDO} systemctl restart docker; else ${SUDO} systemctl enable --now docker; fi
    elif command -v service >/dev/null 2>&1; then
        if [[ "${action}" == "restart" ]]; then ${SUDO} service docker restart; else ${SUDO} service docker start; fi
    else
        warn "未检测到 systemctl 或 service 命令，请手动确认 Docker 守护进程已启动。"
    fi
}

compose_app() {
    local files=(-f "${CICD_DIR}/deploy/docker-compose.app.yml")
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" && -f "${CICD_DIR}/deploy/docker-compose.pg-port.yml" ]]; then
        files+=(-f "${CICD_DIR}/deploy/docker-compose.pg-port.yml")
    fi
    (
        unset APP_VERSION 2>/dev/null || true
        ${SUDO} docker compose --env-file "${ENV_FILE}" --env-file "${RUNTIME_DIR}/state/release.env" "${files[@]}" "$@"
    )
}

json_get_str() { printf '%s' "$1" | sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" | head -n 1; }
json_get_raw() { printf '%s' "$1" | sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\([A-Za-z0-9_]*\).*/\1/p" | head -n 1; }

# ==============================================================================
# Step 1: 读取 cicd.env、补全默认值、校验配置与前置端口冲突检测
# ==============================================================================
load_and_check_config() {
    if [[ ! -f "${ENV_FILE}" ]]; then
        err "未找到配置文件: ${ENV_FILE}。请先复制模板：cp ${CICD_DIR}/cicd.env.example ${ENV_FILE}"
        exit 1
    fi

    # 仅转换确实含 CRLF 的文本文件，避免无条件重写破坏文件属主与 Docker 构建缓存
    local crlf_files=() f
    while IFS= read -r -d '' f; do crlf_files+=("${f}"); done < <(
        LC_ALL=C grep -IlZr $'\r' "${CICD_DIR}/jenkins" "${CICD_DIR}/deploy" "${CICD_DIR}/pipeline" "${CICD_DIR}/scripts" "${ENV_FILE}" 2>/dev/null || true
    )
    if [[ ${#crlf_files[@]} -gt 0 ]]; then
        log "检测到 ${#crlf_files[@]} 个含 CRLF 行尾的配置文件，自动转换为 LF..."
        ${SUDO} sed -i 's/\r$//' "${crlf_files[@]}"
    fi

    load_env_file "${ENV_FILE}"

    # 1. 命名空间与基础默认值
    local default_ns
    if [[ "$(basename "${CICD_DIR}")" == "cicd" && "$(basename "${DEFAULT_REPO_ROOT}")" != "/" ]]; then
        default_ns="$(sanitize_namespace "$(basename "${DEFAULT_REPO_ROOT}")")"
    else
        default_ns="$(sanitize_namespace "$(basename "${CICD_DIR}")")"
    fi
    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-${default_ns}}")"
    if [[ -z "${NAMESPACE}" ]]; then
        err "无法从当前目录 [${CICD_DIR}] 推导合法命名空间，请在 ${ENV_FILE} 中手动指定 NAMESPACE（英文/数字）。"
        exit 1
    fi
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"

    JENKINS_PORT="${JENKINS_PORT:-20000}"
    APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
    POSTGRES_HOST_PORT="${POSTGRES_HOST_PORT:-5432}"
    BUNDLED_POSTGRES="${BUNDLED_POSTGRES:-true}"
    EXPOSE_POSTGRES_PORT="${EXPOSE_POSTGRES_PORT:-false}"
    SKIP_DB_INIT="${SKIP_DB_INIT:-false}"
    DEFAULT_SOURCE_MODE="${DEFAULT_SOURCE_MODE:-local}"
    INITIAL_LOCAL_BUILD="${INITIAL_LOCAL_BUILD:-true}"
    WAIT_INITIAL_BUILD="${WAIT_INITIAL_BUILD:-true}"
    TRIGGER_MODE="${TRIGGER_MODE:-both}"
    WATCH_BRANCH="${WATCH_BRANCH:-main}"
    POLL_SCM_CRON="${POLL_SCM_CRON:-H/30 * * * *}"
    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
    SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}"
    JENKINS_ADMIN_USER="${JENKINS_ADMIN_USER:-admin}"
    DB_NAME="${DB_NAME:-baosys_db}"
    DB_USERNAME="${DB_USERNAME:-baosys}"
    DB_PORT="${DB_PORT:-5432}"
    MANAGER_DB_SCHEMA="${MANAGER_DB_SCHEMA:-manager}"
    DEFAULT_ADMIN_USERNAME="${DEFAULT_ADMIN_USERNAME:-admin}"

    require_enum DEFAULT_SOURCE_MODE  "local|git"
    require_enum TRIGGER_MODE         "both|webhook|poll|manual"
    require_enum BUNDLED_POSTGRES     "true|false"
    require_enum EXPOSE_POSTGRES_PORT "true|false"
    require_enum SKIP_DB_INIT         "true|false"
    require_enum INITIAL_LOCAL_BUILD  "true|false"
    require_enum WAIT_INITIAL_BUILD   "true|false"
    require_enum USE_CN_MIRRORS       "true|false"

    # 2. 探测本地源码目录（规范化为物理绝对路径）与远程仓库配置
    local src_dir="${LOCAL_SOURCE_DIR:-}"
    if [[ -z "${src_dir}" || "${src_dir}" == "${RUNTIME_DIR}/empty-source" ]]; then src_dir="${DEFAULT_REPO_ROOT}"; fi
    if [[ -d "${src_dir}" ]]; then src_dir="$(cd -- "${src_dir}" && pwd -P)"; else src_dir="${src_dir%/}"; fi

    if [[ -f "${src_dir}/pom.xml" && -d "${src_dir}/baosys-manager" ]]; then
        HAS_LOCAL_SOURCE="true"
        LOCAL_SOURCE_DIR="${src_dir}"
        log "已检测到本地工程源码目录（直接挂载原地构建，零复制）: ${LOCAL_SOURCE_DIR}"
    else
        HAS_LOCAL_SOURCE="false"
        LOCAL_SOURCE_DIR="${RUNTIME_DIR}/empty-source"
        warn "目录 [${src_dir}] 未包含完整 BaoSys 源码（缺少 pom.xml 或 baosys-manager），仅支持 git 模式。"
    fi

    if [[ -z "${GIT_REPO_URL:-}" || "${GIT_REPO_URL}" == *"your-org"* || "${GIT_REPO_URL}" == *"CHANGE_ME"* ]]; then
        if [[ "${DEFAULT_SOURCE_MODE}" == "local" && "${HAS_LOCAL_SOURCE}" == "true" ]]; then
            warn "未配置有效远程仓库 GIT_REPO_URL，自动启用纯本地模式（TRIGGER_MODE=manual）。"
            GIT_REPO_URL=""
            TRIGGER_MODE="manual"
        else
            err "请先在 ${ENV_FILE} 中配置有效的 GIT_REPO_URL，或在完整代码工程目录内以 DEFAULT_SOURCE_MODE=local 运行。"
            exit 1
        fi
    fi

    # 3. 探测宿主机地址并同步公开 Origin（80 端口自动省略 :80，自定义 HTTPS 域名保留不变）
    if [[ -z "${SERVER_HOST:-}" || "${SERVER_HOST}" == "CHANGE_ME" ]]; then
        SERVER_HOST="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
        if [[ -z "${SERVER_HOST}" ]]; then
            SERVER_HOST="127.0.0.1"
            warn "未能自动探测本机 IP，暂设为 127.0.0.1，请按需修改 ${ENV_FILE} 中的 SERVER_HOST。"
        else
            log "自动探测到本机地址 SERVER_HOST=${SERVER_HOST}"
        fi
    fi
    local default_origin="http://${SERVER_HOST}:${APP_HTTP_PORT}"
    if [[ "${APP_HTTP_PORT}" == "80" ]]; then default_origin="http://${SERVER_HOST}"; fi
    local escaped_host
    escaped_host="$(printf '%s' "${SERVER_HOST}" | sed 's/\./\\./g')"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN:-}"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN%/}"
    if [[ -z "${APP_PUBLIC_ORIGIN}" || "${APP_PUBLIC_ORIGIN}" =~ ^http://${escaped_host}(:[0-9]+)?$ ]]; then
        APP_PUBLIC_ORIGIN="${default_origin}"
    fi

    # 4. 内置数据库默认连接参数
    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ -z "${DB_HOST:-}" || "${DB_HOST}" == "127.0.0.1" || "${DB_HOST}" == "localhost" ]]; then DB_HOST="baosys-postgres"; fi
        DB_PORT="5432"
    fi

    # 5. 前置端口格式与冲突检测
    validate_port "${JENKINS_PORT}" "JENKINS_PORT"
    validate_port "${APP_HTTP_PORT}" "APP_HTTP_PORT"
    if [[ "${JENKINS_PORT}" == "${APP_HTTP_PORT}" ]]; then
        err "JENKINS_PORT (${JENKINS_PORT}) 与 APP_HTTP_PORT (${APP_HTTP_PORT}) 不能相同。"
        exit 1
    fi
    log "CI/CD 运行目录: ${CICD_DIR} | Docker 命名空间: ${NAMESPACE}"
    check_port_available "${JENKINS_PORT}" "JENKINS_PORT" "${NAMESPACE}-jenkins"
    check_port_available "${APP_HTTP_PORT}" "APP_HTTP_PORT" "${NAMESPACE}-app"

    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        validate_port "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT"
        if [[ "${POSTGRES_HOST_PORT}" == "${JENKINS_PORT}" || "${POSTGRES_HOST_PORT}" == "${APP_HTTP_PORT}" ]]; then
            err "POSTGRES_HOST_PORT (${POSTGRES_HOST_PORT}) 不能与 JENKINS_PORT 或 APP_HTTP_PORT 相同。"
            exit 1
        fi
        check_port_available "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT" "${NAMESPACE}-app"
        log "前置端口检测通过：JENKINS=${JENKINS_PORT}, APP=${APP_HTTP_PORT}, PG=${POSTGRES_HOST_PORT}（对外暴露）。"
    else
        log "前置端口检测通过：JENKINS=${JENKINS_PORT}, APP=${APP_HTTP_PORT}（PostgreSQL 不对外暴露）。"
    fi
}

# ==============================================================================
# Step 2: 检测并自动安装 Docker、Docker Compose v2 与 curl
# ==============================================================================
ensure_docker() {
    if ! command -v curl >/dev/null 2>&1; then
        warn "未检测到 curl，尝试自动安装..."
        pkg_install curl || warn "未能自动安装 curl，后续将自动回退容器内探活。"
    fi

    if ! command -v docker >/dev/null 2>&1; then
        log "未检测到 Docker，使用官方脚本自动安装 Docker CE 与 Compose 插件..."
        command -v curl >/dev/null 2>&1 || { err "缺少 curl 无法自动安装 Docker，请手动安装后重试。"; exit 1; }
        if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
            curl -fsSL https://get.docker.com | ${SUDO} sh -s -- --mirror Aliyun
        else
            curl -fsSL https://get.docker.com | ${SUDO} sh
        fi
        docker_service_ctl enable_start
        local target_user="${SUDO_USER:-${USER:-}}"
        if [[ -n "${target_user}" && "${target_user}" != "root" ]]; then
            ${SUDO} usermod -aG docker "${target_user}" || true
        fi
        log "Docker 安装并启动完成。"
    else
        log "检测到已安装 Docker: $(docker --version)"
    fi

    if [[ ! -f /etc/docker/daemon.json ]]; then
        ${SUDO} mkdir -p /etc/docker
        local mirror_line=""
        if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
            mirror_line='  "registry-mirrors": ["https://docker.m.daocloud.io", "https://docker.1ms.run", "https://docker.xuanyuan.me"],'
        fi
        printf '{\n%s\n  "log-driver": "json-file",\n  "log-opts": {\n    "max-size": "50m",\n    "max-file": "3"\n  }\n}\n' "${mirror_line}" \
            | sed '/^$/d' | ${SUDO} tee /etc/docker/daemon.json >/dev/null
        log "已写入默认 /etc/docker/daemon.json（USE_CN_MIRRORS=${USE_CN_MIRRORS}），重启 Docker 生效..."
        docker_service_ctl restart
    fi

    if ! ${SUDO} docker info >/dev/null 2>&1; then
        log "Docker 服务未运行，尝试启动..."
        docker_service_ctl enable_start
    fi

    if ! ${SUDO} docker compose version >/dev/null 2>&1; then
        warn "未检测到 docker compose v2 插件，尝试自动补装..."
        pkg_install docker-compose-plugin || { err "无法自动安装 docker-compose-plugin，请手动安装后重试。"; exit 1; }
    fi
    log "Docker Compose 版本: $(${SUDO} docker compose version)"
}

# ==============================================================================
# Step 3: 初始化 runtime 目录、生成随机强密码、同步 cicd.env 并按需授权
# ==============================================================================
init_runtime_and_secrets() {
    log "原地初始化运行时目录: ${RUNTIME_DIR}"
    ${SUDO} mkdir -p \
        "${RUNTIME_DIR}/jenkins_home" \
        "${RUNTIME_DIR}"/cache/{m2,npm,node} \
        "${RUNTIME_DIR}"/data/{keys,postgres} \
        "${RUNTIME_DIR}"/logs/{baosys-manager,baosys-manager-web,nginx} \
        "${RUNTIME_DIR}/state"
    if [[ "${HAS_LOCAL_SOURCE}" == "false" ]]; then ${SUDO} mkdir -p "${LOCAL_SOURCE_DIR}"; fi
    if [[ ! -f "${RUNTIME_DIR}/state/release.env" ]]; then
        echo "APP_VERSION=latest" | ${SUDO} tee "${RUNTIME_DIR}/state/release.env" >/dev/null
    fi

    ensure_secret "${ENV_FILE}" "WEBHOOK_TOKEN" 32
    ensure_secret "${ENV_FILE}" "JENKINS_ADMIN_PASSWORD" 20
    ensure_secret "${ENV_FILE}" "DB_PASSWORD" 24
    ensure_secret "${ENV_FILE}" "DEFAULT_ADMIN_PASSWORD" 16 "Bao" "!"

    # APP_VERSION 统一由 runtime/state/release.env 管理，避免 cicd.env 残留 latest 覆盖发布版本
    if ${SUDO} grep -q "^APP_VERSION=" "${ENV_FILE}"; then ${SUDO} sed -i "/^APP_VERSION=/d" "${ENV_FILE}"; fi
    sync_env_keys "${ENV_FILE}" \
        CICD_DIR NAMESPACE IMAGE_PREFIX DOCKER_NETWORK_NAME \
        SERVER_HOST APP_PUBLIC_ORIGIN LOCAL_SOURCE_DIR \
        DEFAULT_SOURCE_MODE INITIAL_LOCAL_BUILD WAIT_INITIAL_BUILD \
        GIT_REPO_URL TRIGGER_MODE EXPOSE_POSTGRES_PORT POSTGRES_HOST_PORT \
        DB_HOST DB_PORT

    # 按需增量授权 Jenkins 容器 (UID 1000)，跳过 .git 与 cicd/（保护 data/postgres）
    ${SUDO} find "${RUNTIME_DIR}/jenkins_home" "${RUNTIME_DIR}/cache" "${RUNTIME_DIR}/logs" "${RUNTIME_DIR}/state" \
        \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
    if [[ "${HAS_LOCAL_SOURCE}" == "true" ]]; then
        log "按需为 Jenkins 容器 (UID 1000) 授予本地源码目录写权限（跳过 cicd 与 .git）..."
        if [[ "$(stat -c '%u:%g' "${LOCAL_SOURCE_DIR}" 2>/dev/null || true)" != "1000:1000" ]]; then
            ${SUDO} chown 1000:1000 "${LOCAL_SOURCE_DIR}"
        fi
        ${SUDO} find "${LOCAL_SOURCE_DIR}" \
            \( -path "${LOCAL_SOURCE_DIR}/.git" -o -path "${CICD_DIR}" \) -prune \
            -o \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
    fi
}

# ==============================================================================
# Step 4: 生成持久化 RSA-3072 JWT 签名密钥（已存在则永久复用）
# ==============================================================================
init_signing_key() {
    local key_file="${RUNTIME_DIR}/data/keys/signing-jwks.json"
    if [[ -s "${key_file}" ]]; then
        log "检测到已有 JWT 签名密钥，复用: ${key_file}"
        return 0
    fi
    if [[ -e "${key_file}" ]]; then
        warn "清理空的残留密钥文件: ${key_file}"
        ${SUDO} rm -f "${key_file}"
    fi

    log "首次生成持久化 JWT 签名私钥: ${key_file}"
    ${SUDO} docker run --rm \
        -v "${RUNTIME_DIR}/data/keys:/keys" \
        -v "${CICD_DIR}/scripts:/scripts:ro" \
        maven:3.9-eclipse-temurin-25 \
        java /scripts/GenerateSigningKey.java /keys/signing-jwks.json
    ${SUDO} chown 1000:1000 "${key_file}"
    ${SUDO} chmod 640 "${key_file}"
}

# ==============================================================================
# Step 5: 创建或校对独立 Docker 固定子网（冲突时自动顺延分配）
# ==============================================================================
init_docker_network() {
    sync_subnet() {
        SUBNET_CIDR="$1"
        NGINX_STATIC_IP="$2"
        GATEWAY_TRUSTED_PROXIES="$(printf '%s' "$2" | sed 's/\./\\./g')"
        sync_env_keys "${ENV_FILE}" SUBNET_CIDR NGINX_STATIC_IP GATEWAY_TRUSTED_PROXIES
    }
    align_subnet() {
        if [[ "$1" =~ ^([0-9]+\.[0-9]+\.[0-9]+)\.0/24$ ]]; then
            local prefix="${BASH_REMATCH[1]}"
            if [[ "${NGINX_STATIC_IP}" != "${prefix}."* ]]; then
                warn "NGINX_STATIC_IP (${NGINX_STATIC_IP}) 与子网 $1 不匹配，自动同步为 ${prefix}.10。"
                sync_subnet "$1" "${prefix}.10"
            elif [[ "${SUBNET_CIDR}" != "$1" ]]; then
                sync_subnet "$1" "${NGINX_STATIC_IP}"
            fi
        fi
    }

    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        local actual_subnet
        actual_subnet="$(${SUDO} docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}}{{end}}' "${DOCKER_NETWORK_NAME}" 2>/dev/null || true)"
        log "Docker 网络 [${DOCKER_NETWORK_NAME}] 已存在（子网: ${actual_subnet:-未知}）。"
        if [[ -n "${actual_subnet}" ]]; then align_subnet "${actual_subnet}"; fi
        return 0
    fi

    align_subnet "${SUBNET_CIDR}"
    log "创建 Docker 隔离网络 [${DOCKER_NETWORK_NAME}] (子网: ${SUBNET_CIDR})..."
    if ${SUDO} docker network create --driver bridge --subnet "${SUBNET_CIDR}" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        return 0
    fi

    warn "子网 ${SUBNET_CIDR} 冲突，自动探测可用子网..."
    local octet
    for octet in {1..50}; do
        if ${SUDO} docker network create --driver bridge --subnet "10.228.${octet}.0/24" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
            sync_subnet "10.228.${octet}.0/24" "10.228.${octet}.10"
            log "已自动分配并同步子网 ${SUBNET_CIDR}（Nginx 固定 IP: ${NGINX_STATIC_IP}）。"
            return 0
        fi
    done

    err "无法自动分配可用的 Docker 子网，请手动修改 ${ENV_FILE} 中的 SUBNET_CIDR 后重试。"
    exit 1
}

# ==============================================================================
# Step 6: 启动内置 PostgreSQL 17 或为外部 PostgreSQL 自动建库
# ==============================================================================
init_postgres_db() {
    if [[ "${SKIP_DB_INIT}" == "true" ]]; then
        log "已按配置跳过数据库初始化（SKIP_DB_INIT=true）。"
        return 0
    fi

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        local port_tip="端口不对外暴露"
        if [[ "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then port_tip="对外映射端口: ${POSTGRES_HOST_PORT}->5432"; fi
        log "启动内置隔离 PostgreSQL 17 容器 (命名空间: ${NAMESPACE}-app，${port_tip})..."
        if compose_app --profile bundled-db up -d --wait baosys-postgres; then
            log "内置 PostgreSQL 已就绪（库: ${DB_NAME}，表结构由 Flyway 自动初始化）。"
        else
            warn "内置 PostgreSQL 未在超时内就绪，请检查日志：docker compose --env-file ${ENV_FILE} -f ${CICD_DIR}/deploy/docker-compose.app.yml logs baosys-postgres"
        fi
        return 0
    fi

    if [[ -z "${DB_HOST:-}" || -z "${DB_NAME:-}" ]]; then
        warn "cicd.env 未配置 DB_HOST 或 DB_NAME，跳过外部建库。"
        return 0
    fi
    if [[ ! "${DB_NAME}" =~ ^[A-Za-z_][A-Za-z0-9_-]*$ ]]; then
        err "DB_NAME 包含非法字符（仅允许字母/数字/下划线/短横线）: ${DB_NAME}"
        exit 1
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
        log "外部数据库 [${DB_NAME}] 创建成功（表结构由 Flyway 自动初始化）。"
    else
        warn "自动连接并创建数据库 [${DB_NAME}] 失败，请手动确认 PostgreSQL 连通性并创建数据库 ${DB_NAME}。"
    fi
}

# ==============================================================================
# Step 7: 构建并启动定制 Jenkins 容器并等待就绪
# ==============================================================================
deploy_jenkins() {
    local docker_gid
    docker_gid="$(stat -c '%g' /var/run/docker.sock)"
    log "宿主机 docker.sock GID=${docker_gid}，构建并启动 Jenkins (命名空间: ${NAMESPACE}-jenkins)..."

    ${SUDO} env DOCKER_GID="${docker_gid}" docker compose \
        --env-file "${ENV_FILE}" \
        -f "${CICD_DIR}/jenkins/docker-compose.jenkins.yml" \
        up -d --build --force-recreate

    log "等待 Jenkins 服务启动 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local elapsed=0 code=""
    while (( elapsed < 150 )); do
        if command -v curl >/dev/null 2>&1; then
            code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${JENKINS_PORT}/login" || true)"
        else
            code="$(${SUDO} docker compose --env-file "${ENV_FILE}" -f "${CICD_DIR}/jenkins/docker-compose.jenkins.yml" \
                exec -T baosys-jenkins curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:8080/login" 2>/dev/null || true)"
        fi
        if [[ "${code}" == "200" ]]; then
            log "Jenkins 已就绪！（耗时 ${elapsed}s）"
            return 0
        fi
        sleep 3
        elapsed=$((elapsed + 3))
    done

    err "Jenkins 在 150s 内未就绪，请检查日志：docker compose --env-file ${ENV_FILE} -f ${CICD_DIR}/jenkins/docker-compose.jenkins.yml logs --tail 100"
    exit 1
}

# ==============================================================================
# Step 8: 触发首个本地版本自动构建与部署（可在 cicd.env 关闭或切后台等待）
# ==============================================================================
trigger_initial_local_build() {
    if [[ "${INITIAL_LOCAL_BUILD}" != "true" ]]; then
        INITIAL_BUILD_STATUS="已跳过（INITIAL_LOCAL_BUILD=false）"
        log "已跳过首个本地版本自动构建。"
        return 0
    fi
    if [[ "${DEFAULT_SOURCE_MODE}" != "local" ]]; then
        INITIAL_BUILD_STATUS="已跳过（DEFAULT_SOURCE_MODE=${DEFAULT_SOURCE_MODE}）"
        log "当前默认源码模式为 ${DEFAULT_SOURCE_MODE}，不自动触发本地构建。"
        return 0
    fi
    if [[ "${HAS_LOCAL_SOURCE}" != "true" ]]; then
        INITIAL_BUILD_STATUS="已跳过（未检测到本地工程源码目录）"
        warn "未检测到本地源码目录，跳过首个本地版本自动构建。"
        return 0
    fi
    if ! command -v curl >/dev/null 2>&1; then
        INITIAL_BUILD_STATUS="未自动触发（宿主机缺少 curl，请在 Jenkins 页面手动点击 Build）"
        warn "宿主机未安装 curl，请登录 Jenkins 后手动触发 baosys-deploy。"
        return 0
    fi

    local base_url="http://127.0.0.1:${JENKINS_PORT}"
    local auth="${JENKINS_ADMIN_USER}:${JENKINS_ADMIN_PASSWORD}"
    local cookie_jar headers_file
    cookie_jar="$(mktemp)"
    headers_file="$(mktemp)"
    cleanup_tmp() { rm -f "${cookie_jar}" "${headers_file}"; }

    # 1. 等待 baosys-deploy 任务就绪
    log "等待 Jenkins 流水线 baosys-deploy 初始化就绪..."
    local elapsed=0 job_code=""
    while (( elapsed < 60 )); do
        job_code="$(curl -s -o /dev/null -w '%{http_code}' -u "${auth}" "${base_url}/job/baosys-deploy/api/json" || true)"
        if [[ "${job_code}" == "200" ]]; then break; fi
        sleep 2
        elapsed=$((elapsed + 2))
    done
    if [[ "${job_code}" != "200" ]]; then
        cleanup_tmp
        INITIAL_BUILD_STATUS="自动触发失败（baosys-deploy 未就绪，HTTP ${job_code}）"
        warn "等待 baosys-deploy 就绪超时，请登录 Jenkins 后手动触发构建。"
        return 0
    fi

    # 2. 获取 Crumb 并触发本地首版构建
    local crumb_json crumb_field crumb_val trigger_code queue_loc
    crumb_json="$(curl -s -c "${cookie_jar}" -u "${auth}" "${base_url}/crumbIssuer/api/json" || true)"
    crumb_field="$(json_get_str "${crumb_json}" crumbRequestField)"
    crumb_val="$(json_get_str "${crumb_json}" crumb)"

    local curl_args=(-sS -D "${headers_file}" -o /dev/null -w '%{http_code}' -b "${cookie_jar}" -u "${auth}")
    if [[ -n "${crumb_field}" && -n "${crumb_val}" ]]; then curl_args+=(-H "${crumb_field}: ${crumb_val}"); fi

    log "自动触发首个本地版本构建与部署（baosys-deploy, SOURCE_MODE=local）..."
    trigger_code="$(curl "${curl_args[@]}" -X POST "${base_url}/job/baosys-deploy/buildWithParameters" \
        --data-urlencode "SOURCE_MODE=local" \
        --data-urlencode "ACTION=build-and-deploy" \
        --data-urlencode "SKIP_TESTS=true" \
        --data-urlencode "FORCE_REBUILD=true" || true)"
    queue_loc="$(grep -i '^Location:' "${headers_file}" | tail -n 1 | awk '{print $2}' | tr -d '\r\n' || true)"

    if [[ "${trigger_code}" != "201" && "${trigger_code}" != "200" ]]; then
        cleanup_tmp
        INITIAL_BUILD_STATUS="自动触发失败（HTTP ${trigger_code}，请登录 Jenkins 手动触发）"
        warn "自动触发 baosys-deploy 返回 HTTP ${trigger_code}，请登录 Jenkins 手动触发构建。"
        return 0
    fi

    # 3. 轮询构建队列获取构建号
    local build_num="" cancelled="false"
    if [[ -n "${queue_loc}" ]]; then
        local queue_path="${queue_loc#*://*/}"
        local queue_api="${base_url}/${queue_path#/}"
        queue_api="${queue_api%/}/api/json"
        elapsed=0
        while (( elapsed < 60 )); do
            local q_json
            q_json="$(curl -s -u "${auth}" "${queue_api}" || true)"
            if [[ "$(json_get_raw "${q_json}" cancelled)" == "true" ]]; then cancelled="true"; break; fi
            build_num="$(printf '%s' "${q_json}" | sed -n 's/.*"executable"[[:space:]]*:[[:space:]]*{[^}]*"number"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p')"
            if [[ -n "${build_num}" ]]; then break; fi
            sleep 2
            elapsed=$((elapsed + 2))
        done
    fi

    if [[ "${cancelled}" == "true" ]]; then
        cleanup_tmp
        INITIAL_BUILD_STATUS="队列项已取消（请前往 Jenkins 查看原因）"
        warn "baosys-deploy 队列任务被取消，请登录 Jenkins 检查状态。"
        return 0
    fi

    if [[ -n "${build_num}" ]]; then
        INITIAL_BUILD_URL="http://${SERVER_HOST}:${JENKINS_PORT}/job/baosys-deploy/${build_num}/console"
        log "已触发首个本地构建 #${build_num}，实时日志地址: ${INITIAL_BUILD_URL}"
    else
        INITIAL_BUILD_URL="http://${SERVER_HOST}:${JENKINS_PORT}/job/baosys-deploy/"
        log "已加入 Jenkins 构建队列，查看地址: ${INITIAL_BUILD_URL}"
    fi

    if [[ "${WAIT_INITIAL_BUILD}" != "true" || -z "${build_num}" ]]; then
        cleanup_tmp
        INITIAL_BUILD_STATUS="已触发后台构建（查看进度: ${INITIAL_BUILD_URL}）"
        return 0
    fi

    # 4. 前台等待构建完成（Ctrl+C 仅退出等待，不影响 Jenkins 后台继续构建）
    log "正在等待首个本地版本构建与部署完成（首次下载依赖可能需要 3~8 分钟；按 Ctrl+C 仅退出等待）..."
    local interrupted="false" build_elapsed=0 build_result=""
    trap 'interrupted="true"' INT
    while (( build_elapsed < 1800 )) && [[ "${interrupted}" == "false" ]]; do
        local b_json building
        b_json="$(curl -s -u "${auth}" "${base_url}/job/baosys-deploy/${build_num}/api/json?tree=building,result" || true)"
        building="$(json_get_raw "${b_json}" building)"
        build_result="$(json_get_str "${b_json}" result)"
        if [[ "${building}" == "false" && -n "${build_result}" ]]; then break; fi
        if (( build_elapsed > 0 && build_elapsed % 30 == 0 )); then
            local wf_json cur_stage
            wf_json="$(curl -s -u "${auth}" "${base_url}/job/baosys-deploy/${build_num}/wfapi/describe" 2>/dev/null || true)"
            cur_stage="$(printf '%s' "${wf_json}" | sed -n 's/.*"name"[[:space:]]*:[[:space:]]*"\([^"]*\)"[^{}]*"status"[[:space:]]*:[[:space:]]*"IN_PROGRESS".*/\1/p' | tail -n 1 || true)"
            log "首个本地版本构建进行中（已耗时 ${build_elapsed}s${cur_stage:+，当前阶段: ${cur_stage}}）... 日志: ${INITIAL_BUILD_URL}"
        fi
        sleep 5 || true
        build_elapsed=$((build_elapsed + 5))
    done
    trap - INT
    cleanup_tmp

    if [[ "${interrupted}" == "true" ]]; then
        echo ""
        warn "已退出前台等待，Jenkins 仍在后台执行构建 #${build_num}：${INITIAL_BUILD_URL}"
        INITIAL_BUILD_STATUS="后台构建中（#${build_num}，${INITIAL_BUILD_URL}）"
    elif [[ "${build_result}" == "SUCCESS" ]]; then
        log "首个本地版本构建并部署上线成功！（#${build_num}，耗时约 ${build_elapsed}s）"
        INITIAL_BUILD_STATUS="成功上线（#${build_num}，${INITIAL_BUILD_URL}）"
    elif [[ -n "${build_result}" ]]; then
        err "首个本地版本构建失败（#${build_num}，状态: ${build_result}），输出最后 50 行控制台日志："
        curl -s -u "${auth}" "${base_url}/job/baosys-deploy/${build_num}/consoleText" | tail -n 50 || true
        INITIAL_BUILD_STATUS="构建失败（#${build_num}，状态: ${build_result}，详见 ${INITIAL_BUILD_URL}）"
        return 1
    else
        warn "等待首个本地版本构建超过 1800s，请前往 Jenkins 页面查看实时进度：${INITIAL_BUILD_URL}"
        INITIAL_BUILD_STATUS="等待超时，仍在执行（#${build_num}，${INITIAL_BUILD_URL}）"
    fi
}

# ==============================================================================
# Step 9: 输出部署摘要
# ==============================================================================
print_summary() {
    local git_repo_display="${GIT_REPO_URL:-（未配置，当前为纯本地构建模式）}"
    local pg_expose_display="未对外暴露"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        pg_expose_display="已对外映射 ${SERVER_HOST}:${POSTGRES_HOST_PORT} -> 5432"
    elif [[ "${BUNDLED_POSTGRES}" != "true" ]]; then
        pg_expose_display="外部数据库"
    fi

    cat <<EOF

================================================================================
  BaoSys 单机 CI/CD 与运行环境部署完成！
================================================================================
  0. 实例隔离信息 :
     CI/CD 目录       : ${CICD_DIR}（运行时数据: ${RUNTIME_DIR}）
     Docker 命名空间  : ${NAMESPACE}-jenkins / ${NAMESPACE}-app
     Docker 网络      : ${DOCKER_NETWORK_NAME} (${SUBNET_CIDR}, Nginx IP: ${NGINX_STATIC_IP})
     本地镜像前缀     : ${IMAGE_PREFIX}-*

  1. Jenkins 访问地址 : http://${SERVER_HOST}:${JENKINS_PORT}
     管理员账号       : ${JENKINS_ADMIN_USER}
     管理员密码       : ${JENKINS_ADMIN_PASSWORD}
     流水线 / 轮询器  : baosys-deploy / baosys-branch-poller（默认源码模式: ${DEFAULT_SOURCE_MODE} | 触发模式: ${TRIGGER_MODE}）

  2. 本地源码与首版构建 :
     本地源码目录     : ${LOCAL_SOURCE_DIR}（可用: ${HAS_LOCAL_SOURCE}，直接挂载原地构建，零复制）
     首版构建状态     : ${INITIAL_BUILD_STATUS}
     更新配置方式     : 修改 ${ENV_FILE} 后再次无参运行 sudo bash ${CICD_DIR}/install-cicd.sh

  3. 远程仓库与自动监控 :
     仓库地址 / 分支  : ${git_repo_display} (${WATCH_BRANCH})
     触发模式 / 周期  : ${TRIGGER_MODE}（轮询: ${POLL_SCM_CRON}）
     说明             : Webhook 推送与定时轮询会自动切为 git 模式；手动 Build 默认使用 ${DEFAULT_SOURCE_MODE} 模式。
EOF
    if [[ -n "${GIT_REPO_URL:-}" && ( "${TRIGGER_MODE}" == "both" || "${TRIGGER_MODE}" == "webhook" ) ]]; then
        cat <<EOF

  4. Webhook 推送触发（支持 Gitea/Gitee/GitHub/GitLab）:
     目标 URL         : http://${SERVER_HOST}:${JENKINS_PORT}/generic-webhook-trigger/invoke?token=${WEBHOOK_TOKEN}
     方法 / 类型      : POST | application/json | 触发事件: Push
EOF
    fi
    cat <<EOF

  5. 应用统一访问入口（Nginx 路由）:
     Manager 管理端   : ${APP_PUBLIC_ORIGIN}/baosys-manager/
     初始管理员账号   : ${DEFAULT_ADMIN_USERNAME} / ${DEFAULT_ADMIN_PASSWORD}
     数据库           : BUNDLED_POSTGRES=${BUNDLED_POSTGRES} (${DB_HOST}:${DB_PORT}/${DB_NAME}, schema: ${MANAGER_DB_SCHEMA}, 端口: ${pg_expose_display})
     子系统路由目录   : ${CICD_DIR}/deploy/nginx/subsystems/
================================================================================
EOF
}

main() {
    load_and_check_config
    ensure_docker
    init_runtime_and_secrets
    init_signing_key
    init_docker_network
    init_postgres_db
    deploy_jenkins
    local build_rc=0
    trigger_initial_local_build || build_rc=$?
    print_summary
    return "${build_rc}"
}

main "$@"
