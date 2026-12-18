#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD + 运行环境一键部署脚本（原地执行，本地源码零复制构建）
# ==============================================================================
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
CICD_DIR="${SCRIPT_DIR}"
DEFAULT_REPO_ROOT="$(cd -- "${SCRIPT_DIR}/.." && pwd -P)"
RUNTIME_DIR="${CICD_DIR}/runtime"

OVERRIDE_REPO="" OVERRIDE_BRANCH="" OVERRIDE_TRIGGER=""
OVERRIDE_SOURCE_DIR="" OVERRIDE_SOURCE_MODE=""
OVERRIDE_INITIAL_BUILD="" OVERRIDE_WAIT_BUILD=""
OVERRIDE_EXPOSE_PG="" OVERRIDE_PG_PORT=""
SKIP_DB_INIT="false"
EXPOSE_POSTGRES_PORT="false" POSTGRES_HOST_PORT="5432"
HAS_LOCAL_SOURCE="false" INITIAL_BUILD_STATUS="未触发" INITIAL_BUILD_URL=""

usage() {
    cat <<'EOF'
BaoSys 单机 CI/CD + 运行环境一键部署脚本（原地执行，本地源码零复制构建）
用法：
  bash install-cicd.sh [--source-dir <本地工程目录>] [--source-mode <local|git>]
                       [--repo <仓库地址>] [--branch <分支名>]
                       [--trigger <both|webhook|poll|manual>]
                       [--expose-pg | --expose-pg-port <端口> | --no-expose-pg]
                       [--no-initial-build] [--no-wait] [--skip-db-init]
说明：
  1. 本脚本直接在当前 cicd/ 目录原地运行，不复制脚本、模板或源码；运行时数据统一存放于 cicd/runtime/。
  2. 运行前需先在当前脚本目录准备好 cicd.env（可从 cicd.env.example 复制）。
  3. 默认以 local 模式运行：直接将工程目录（cicd/ 上一级目录，或 --source-dir 指定目录）挂载进 Jenkins 原地构建，
     全程零源码复制、不调用 git 命令；后续若配置了远程仓库，Webhook/轮询仍可自动以 git 模式拉取发版。
  4. 内置 PostgreSQL 端口默认不对外暴露（EXPOSE_POSTGRES_PORT=false），可通过 --expose-pg 或 --expose-pg-port <端口> 开启宿主机端口映射。
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --source-dir)       OVERRIDE_SOURCE_DIR="${2:?--source-dir 需要指定本地工程目录}"; shift 2 ;;
        --source-mode)      OVERRIDE_SOURCE_MODE="${2:?--source-mode 需要指定 local 或 git}"; shift 2 ;;
        --repo)             OVERRIDE_REPO="${2:?--repo 需要指定 Git 仓库地址}"; shift 2 ;;
        --branch)           OVERRIDE_BRANCH="${2:?--branch 需要指定分支名}"; shift 2 ;;
        --trigger)          OVERRIDE_TRIGGER="${2:?--trigger 需要指定 both / webhook / poll / manual}"; shift 2 ;;
        --expose-pg)        OVERRIDE_EXPOSE_PG="true"; shift ;;
        --expose-pg-port)   OVERRIDE_EXPOSE_PG="true"; OVERRIDE_PG_PORT="${2:?--expose-pg-port 需要指定宿主机端口}"; shift 2 ;;
        --no-expose-pg)     OVERRIDE_EXPOSE_PG="false"; shift ;;
        --no-initial-build) OVERRIDE_INITIAL_BUILD="false"; shift ;;
        --no-wait)          OVERRIDE_WAIT_BUILD="false"; shift ;;
        --skip-db-init)     SKIP_DB_INIT="true"; shift ;;
        -y|--yes)           shift ;; # 保留兼容参数（原地执行无需确认）
        -h|--help)          usage; exit 0 ;;
        *)                  echo "[ERROR] 未知参数: $1" >&2; exit 1 ;;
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
cat_file() {
    local file="$1"
    if [[ -r "${file}" ]]; then
        cat "${file}"
    else
        ${SUDO} cat "${file}"
    fi
}

fix_env_permissions() {
    local file="$1"
    ${SUDO} chown 1000:1000 "${file}"
    ${SUDO} chmod 640 "${file}"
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

remove_env_key() {
    local file="$1" key="$2"
    if ${SUDO} grep -q "^${key}=" "${file}"; then
        ${SUDO} sed -i "/^${key}=/d" "${file}"
    fi
}

read_env_value() {
    local file="$1" key="$2" val=""
    val="$(cat_file "${file}" 2>/dev/null | grep -E "^[[:space:]]*${key}=" | tail -n 1 | cut -d'=' -f2- | tr -d '\r' || true)"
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
    done < <(cat_file "${file}")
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
    p="${p:-/}"
    if [[ -d "${p}" ]]; then
        (cd -- "${p}" && pwd -P)
    else
        printf '%s' "${p}"
    fi
}

escape_regex_dots() {
    printf '%s' "$1" | sed 's/\./\\./g'
}

validate_port() {
    local port="$1" label="$2"
    if [[ ! "${port}" =~ ^[0-9]+$ ]] || (( port < 1 || port > 65535 )); then
        err "${label} 必须是 1~65535 之间的整数端口，当前值: ${port}"
        exit 1
    fi
}

sanitize_namespace() {
    printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9_-]+/-/g; s/^[^a-z0-9]+//; s/[-_]+$//'
}

derive_default_namespace() {
    local cicd_base parent_base
    cicd_base="$(basename "${CICD_DIR}")"
    if [[ "${cicd_base}" == "cicd" ]]; then
        parent_base="$(basename "${DEFAULT_REPO_ROOT}")"
        if [[ -n "${parent_base}" && "${parent_base}" != "/" ]]; then
            sanitize_namespace "${parent_base}"
            return 0
        fi
    fi
    sanitize_namespace "${cicd_base}"
}

compute_public_origin() {
    local host="$1" port="$2"
    if [[ "${port}" == "80" ]]; then
        printf 'http://%s' "${host}"
    else
        printf 'http://%s:%s' "${host}" "${port}"
    fi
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
        case "${action}" in
            enable_start) ${SUDO} systemctl enable --now docker ;;
            restart)      ${SUDO} systemctl restart docker ;;
        esac
    elif command -v service >/dev/null 2>&1; then
        case "${action}" in
            enable_start) ${SUDO} service docker start ;;
            restart)      ${SUDO} service docker restart ;;
        esac
    else
        warn "未检测到 systemctl 或 service 命令，请手动确认 Docker 守护进程已启动。"
    fi
}

chown_if_needed() {
    ${SUDO} find "$@" \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
}

strip_crlf_in_place() {
    local files=() f
    while IFS= read -r -d '' f; do
        files+=("${f}")
    done < <(LC_ALL=C grep -IlZr $'\r' "$@" 2>/dev/null || true)
    if [[ ${#files[@]} -gt 0 ]]; then
        log "检测到 ${#files[@]} 个含 CRLF 行尾的配置文件，自动转换为 LF..."
        ${SUDO} sed -i 's/\r$//' "${files[@]}"
    fi
}

compose_app() {
    local compose_files=(-f "${CICD_DIR}/deploy/docker-compose.app.yml")
    if [[ "${BUNDLED_POSTGRES:-true}" == "true" && "${EXPOSE_POSTGRES_PORT:-false}" == "true" && -f "${CICD_DIR}/deploy/docker-compose.pg-port.yml" ]]; then
        compose_files+=(-f "${CICD_DIR}/deploy/docker-compose.pg-port.yml")
    fi
    (
        unset APP_VERSION 2>/dev/null || true
        ${SUDO} docker compose \
            --env-file "${CICD_DIR}/cicd.env" \
            --env-file "${RUNTIME_DIR}/state/release.env" \
            "${compose_files[@]}" \
            "$@"
    )
}

# ------------------------------------------------------------------------------
# Step 0: 预读配置与前置端口冲突检测
# ------------------------------------------------------------------------------
is_port_listening() {
    local port="$1"
    if command -v ss >/dev/null 2>&1; then
        ss -tln 2>/dev/null | awk 'NR>1 {print $4}' | grep -qE "(^|:)${port}$"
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
    local env_file="${CICD_DIR}/cicd.env"
    if [[ ! -f "${env_file}" ]]; then
        err "未找到配置文件: ${env_file}。请先复制模板并修改配置：cp ${CICD_DIR}/cicd.env.example ${env_file}"
        exit 1
    fi

    local env_cn="" env_jport="" env_aport="" env_ns="" env_bundled_pg="" env_expose_pg="" env_pg_port=""
    env_cn="$(read_env_value "${env_file}" "USE_CN_MIRRORS")"
    env_jport="$(read_env_value "${env_file}" "JENKINS_PORT")"
    env_aport="$(read_env_value "${env_file}" "APP_HTTP_PORT")"
    env_ns="$(read_env_value "${env_file}" "NAMESPACE")"
    env_bundled_pg="$(read_env_value "${env_file}" "BUNDLED_POSTGRES")"
    env_expose_pg="$(read_env_value "${env_file}" "EXPOSE_POSTGRES_PORT")"
    env_pg_port="$(read_env_value "${env_file}" "POSTGRES_HOST_PORT")"

    USE_CN_MIRRORS="${env_cn:-${USE_CN_MIRRORS:-true}}"
    JENKINS_PORT="${env_jport:-20000}"
    APP_HTTP_PORT="${env_aport:-8080}"
    BUNDLED_POSTGRES="${env_bundled_pg:-true}"
    EXPOSE_POSTGRES_PORT="${OVERRIDE_EXPOSE_PG:-${env_expose_pg:-false}}"
    POSTGRES_HOST_PORT="${OVERRIDE_PG_PORT:-${env_pg_port:-5432}}"
    NAMESPACE="$(sanitize_namespace "${env_ns:-$(derive_default_namespace)}")"

    if [[ -z "${NAMESPACE}" ]]; then
        err "无法从当前目录 [${CICD_DIR}] 推导合法的 Docker 命名空间，请在 cicd.env 中手动指定 NAMESPACE（英文/数字）。"
        exit 1
    fi
    validate_port "${JENKINS_PORT}" "JENKINS_PORT"
    validate_port "${APP_HTTP_PORT}" "APP_HTTP_PORT"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        validate_port "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT"
    fi
    log "CI/CD 运行目录: ${CICD_DIR} | Docker 命名空间: ${NAMESPACE}"

    if [[ "${JENKINS_PORT}" == "${APP_HTTP_PORT}" ]]; then
        err "JENKINS_PORT (${JENKINS_PORT}) 与 APP_HTTP_PORT (${APP_HTTP_PORT}) 不能相同。"
        exit 1
    fi
    check_port_available "${JENKINS_PORT}" "JENKINS_PORT" "${NAMESPACE}-jenkins"
    check_port_available "${APP_HTTP_PORT}" "APP_HTTP_PORT" "${NAMESPACE}-app"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        if [[ "${POSTGRES_HOST_PORT}" == "${JENKINS_PORT}" || "${POSTGRES_HOST_PORT}" == "${APP_HTTP_PORT}" ]]; then
            err "POSTGRES_HOST_PORT (${POSTGRES_HOST_PORT}) 不能与 JENKINS_PORT (${JENKINS_PORT}) 或 APP_HTTP_PORT (${APP_HTTP_PORT}) 相同。"
            exit 1
        fi
        check_port_available "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT" "${NAMESPACE}-app"
        log "前置端口检测通过：JENKINS_PORT=${JENKINS_PORT}, APP_HTTP_PORT=${APP_HTTP_PORT}, POSTGRES_HOST_PORT=${POSTGRES_HOST_PORT}（对外暴露）。"
    else
        log "前置端口检测通过：JENKINS_PORT=${JENKINS_PORT}, APP_HTTP_PORT=${APP_HTTP_PORT}（PostgreSQL 端口不对外暴露）。"
    fi
}

# ------------------------------------------------------------------------------
# Step 1: 检测并自动安装 Docker & Docker Compose v2
# ------------------------------------------------------------------------------
ensure_docker() {
    if ! command -v curl >/dev/null 2>&1; then
        warn "未检测到 curl，尝试自动安装..."
        pkg_install curl || warn "未能自动安装 curl，后续将自动回退容器内探活。"
    fi

    if ! command -v docker >/dev/null 2>&1; then
        log "未检测到 Docker，使用官方脚本自动安装 Docker CE 与 Docker Compose 插件..."
        if ! command -v curl >/dev/null 2>&1; then
            err "未检测到 curl 且无法自动安装，无法拉取 Docker 官方安装脚本，请手动安装后重试。"
            exit 1
        fi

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
        log "已写入默认 Docker 配置 /etc/docker/daemon.json（USE_CN_MIRRORS=${USE_CN_MIRRORS}），重启 Docker 使配置生效..."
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

# ------------------------------------------------------------------------------
# Step 2: 原地初始化运行时目录、检测本地源码目录（零复制）与同步参数
# ------------------------------------------------------------------------------
prepare_local_source() {
    local env_file="$1"
    local configured_src="" src_dir=""
    configured_src="$(read_env_value "${env_file}" "LOCAL_SOURCE_DIR")"
    if [[ "${configured_src}" == "${RUNTIME_DIR}/empty-source" ]]; then
        configured_src=""
    fi
    src_dir="$(normalize_dir "${OVERRIDE_SOURCE_DIR:-${configured_src:-${DEFAULT_REPO_ROOT}}}")"

    if [[ -f "${src_dir}/pom.xml" && -d "${src_dir}/baosys-manager" ]]; then
        HAS_LOCAL_SOURCE="true"
        LOCAL_SOURCE_DIR="${src_dir}"
        set_env_value "${env_file}" "LOCAL_SOURCE_DIR" "${LOCAL_SOURCE_DIR}"
        log "已检测到本地工程源码目录（直接挂载原地构建，零复制）: ${LOCAL_SOURCE_DIR}"
    else
        HAS_LOCAL_SOURCE="false"
        LOCAL_SOURCE_DIR="${RUNTIME_DIR}/empty-source"
        ${SUDO} mkdir -p "${LOCAL_SOURCE_DIR}"
        set_env_value "${env_file}" "LOCAL_SOURCE_DIR" "${LOCAL_SOURCE_DIR}"
        warn "目录 [${src_dir}] 未包含完整 BaoSys 工程源码（缺少 pom.xml 或 baosys-manager），local 模式不可用，将仅支持 git 模式。"
    fi
}

grant_source_write_permissions() {
    if [[ "${HAS_LOCAL_SOURCE}" != "true" ]]; then
        return 0
    fi
    log "按需为 Jenkins 容器 (UID 1000) 授予本地工程源码目录写权限（自动跳过 cicd 与 .git 目录）..."
    if [[ "$(stat -c '%u:%g' "${LOCAL_SOURCE_DIR}" 2>/dev/null || true)" != "1000:1000" ]]; then
        ${SUDO} chown 1000:1000 "${LOCAL_SOURCE_DIR}"
    fi
    ${SUDO} find "${LOCAL_SOURCE_DIR}" \
        \( -path "${LOCAL_SOURCE_DIR}/.git" -o -path "${CICD_DIR}" \) -prune \
        -o \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
}

init_runtime() {
    log "原地初始化运行时目录: ${RUNTIME_DIR}"
    ${SUDO} mkdir -p \
        "${RUNTIME_DIR}/jenkins_home" \
        "${RUNTIME_DIR}"/cache/{m2,npm,node} \
        "${RUNTIME_DIR}"/data/{keys,postgres} \
        "${RUNTIME_DIR}"/logs/{baosys-manager,baosys-manager-web,nginx} \
        "${RUNTIME_DIR}/state"

    local env_file="${CICD_DIR}/cicd.env"

    # 仅对确实包含 CRLF 的文本文件清理行尾，避免无条件重写破坏文件属主与 Docker 构建缓存
    strip_crlf_in_place "${CICD_DIR}/jenkins" "${CICD_DIR}/deploy" "${CICD_DIR}/pipeline" "${CICD_DIR}/scripts" "${env_file}"

    set_env_value "${env_file}" "CICD_DIR" "${CICD_DIR}"
    set_env_value "${env_file}" "NAMESPACE" "${NAMESPACE}"
    # APP_VERSION 统一由 runtime/state/release.env 管理，避免 cicd.env 残留 latest 覆盖发布版本
    remove_env_key "${env_file}" "APP_VERSION"

    local kv key val
    for kv in \
        "GIT_REPO_URL=${OVERRIDE_REPO}" \
        "WATCH_BRANCH=${OVERRIDE_BRANCH}" \
        "TRIGGER_MODE=${OVERRIDE_TRIGGER}" \
        "LOCAL_SOURCE_DIR=${OVERRIDE_SOURCE_DIR}" \
        "DEFAULT_SOURCE_MODE=${OVERRIDE_SOURCE_MODE}" \
        "INITIAL_LOCAL_BUILD=${OVERRIDE_INITIAL_BUILD}" \
        "WAIT_INITIAL_BUILD=${OVERRIDE_WAIT_BUILD}" \
        "EXPOSE_POSTGRES_PORT=${OVERRIDE_EXPOSE_PG}" \
        "POSTGRES_HOST_PORT=${OVERRIDE_PG_PORT}"; do
        key="${kv%%=*}"; val="${kv#*=}"
        if [[ -n "${val}" ]]; then
            if [[ "${key}" == "LOCAL_SOURCE_DIR" ]]; then
                val="$(normalize_dir "${val}")"
            fi
            log "按参数设置 ${key}=${val}"
            set_env_value "${env_file}" "${key}" "${val}"
        fi
    done

    prepare_local_source "${env_file}"

    if [[ ! -f "${RUNTIME_DIR}/state/release.env" ]]; then
        echo "APP_VERSION=latest" | ${SUDO} tee "${RUNTIME_DIR}/state/release.env" >/dev/null
    fi
}

# ------------------------------------------------------------------------------
# Step 3: 加载校验配置、补齐随机强密码与目录权限
# ------------------------------------------------------------------------------
load_and_validate_env() {
    local env_file="${CICD_DIR}/cicd.env"
    load_env_file "${env_file}"

    DEFAULT_SOURCE_MODE="${DEFAULT_SOURCE_MODE:-local}"
    if [[ ! "${DEFAULT_SOURCE_MODE}" =~ ^(local|git)$ ]]; then
        err "DEFAULT_SOURCE_MODE 仅支持 local 或 git，当前值: ${DEFAULT_SOURCE_MODE}"
        exit 1
    fi
    set_env_value "${env_file}" "DEFAULT_SOURCE_MODE" "${DEFAULT_SOURCE_MODE}"

    INITIAL_LOCAL_BUILD="${INITIAL_LOCAL_BUILD:-true}"
    WAIT_INITIAL_BUILD="${WAIT_INITIAL_BUILD:-true}"
    set_env_value "${env_file}" "INITIAL_LOCAL_BUILD" "${INITIAL_LOCAL_BUILD}"
    set_env_value "${env_file}" "WAIT_INITIAL_BUILD" "${WAIT_INITIAL_BUILD}"

    local has_valid_git_repo="true"
    if [[ -z "${GIT_REPO_URL:-}" || "${GIT_REPO_URL}" == *"your-org"* || "${GIT_REPO_URL}" == *"CHANGE_ME"* ]]; then
        has_valid_git_repo="false"
    fi

    if [[ "${has_valid_git_repo}" == "false" ]]; then
        if [[ "${DEFAULT_SOURCE_MODE}" == "local" && "${HAS_LOCAL_SOURCE}" == "true" ]]; then
            warn "未配置有效远程仓库地址 GIT_REPO_URL，将启用纯本地构建模式（TRIGGER_MODE 自动设为 manual，不执行任何 Git 拉取）。"
            GIT_REPO_URL=""
            TRIGGER_MODE="manual"
            set_env_value "${env_file}" "GIT_REPO_URL" ""
            set_env_value "${env_file}" "TRIGGER_MODE" "manual"
        else
            err "请先配置真实的代码仓库地址 GIT_REPO_URL（编辑 ${env_file} 或传入 --repo <仓库地址>），或在完整代码工程目录内以默认 local 模式运行。"
            exit 1
        fi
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
    if [[ ! "${TRIGGER_MODE}" =~ ^(both|webhook|poll|manual)$ ]]; then
        err "TRIGGER_MODE 仅支持 both / webhook / poll / manual，当前值: ${TRIGGER_MODE}"
        exit 1
    fi

    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-$(derive_default_namespace)}")"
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
    EXPOSE_POSTGRES_PORT="${EXPOSE_POSTGRES_PORT:-false}"
    POSTGRES_HOST_PORT="${POSTGRES_HOST_PORT:-5432}"
    if [[ ! "${EXPOSE_POSTGRES_PORT}" =~ ^(true|false)$ ]]; then
        err "EXPOSE_POSTGRES_PORT 仅支持 true 或 false，当前值: ${EXPOSE_POSTGRES_PORT}"
        exit 1
    fi
    set_env_value "${env_file}" "EXPOSE_POSTGRES_PORT" "${EXPOSE_POSTGRES_PORT}"
    set_env_value "${env_file}" "POSTGRES_HOST_PORT" "${POSTGRES_HOST_PORT}"

    # 统一同步对外公开 Origin（80 端口自动省略 :80，避免 OAuth2 redirect_uri / JWT_ISSUER 错配；自定义 HTTPS 域名则原样保留）
    local default_origin escaped_host
    default_origin="$(compute_public_origin "${SERVER_HOST}" "${APP_HTTP_PORT}")"
    escaped_host="$(escape_regex_dots "${SERVER_HOST}")"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN:-}"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN%/}"
    if [[ -z "${APP_PUBLIC_ORIGIN}" || "${APP_PUBLIC_ORIGIN}" =~ ^http://${escaped_host}(:[0-9]+)?$ ]]; then
        APP_PUBLIC_ORIGIN="${default_origin}"
        set_env_value "${env_file}" "APP_PUBLIC_ORIGIN" "${APP_PUBLIC_ORIGIN}"
    fi

    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
    SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}"

    ensure_secret "${env_file}" "WEBHOOK_TOKEN" 32
    ensure_secret "${env_file}" "JENKINS_ADMIN_PASSWORD" 20
    ensure_secret "${env_file}" "DB_PASSWORD" 24
    ensure_secret "${env_file}" "DEFAULT_ADMIN_PASSWORD" 16 "Bao" "!"

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ -z "${DB_HOST:-}" || "${DB_HOST}" == "127.0.0.1" || "${DB_HOST}" == "localhost" ]]; then
            DB_HOST="baosys-postgres"
            set_env_value "${env_file}" "DB_HOST" "${DB_HOST}"
        fi
        DB_PORT="5432"
        set_env_value "${env_file}" "DB_PORT" "${DB_PORT}"
    fi

    chown_if_needed "${RUNTIME_DIR}/jenkins_home" "${RUNTIME_DIR}/cache" "${RUNTIME_DIR}/logs" "${RUNTIME_DIR}/state"
    fix_env_permissions "${env_file}"

    grant_source_write_permissions

    load_env_file "${env_file}"
}

# ------------------------------------------------------------------------------
# Step 4: 生成持久化 RSA 签名密钥（已存在则复用）
# ------------------------------------------------------------------------------
init_signing_key() {
    local key_file="${RUNTIME_DIR}/data/keys/signing-jwks.json"
    if [[ -s "${key_file}" ]]; then
        log "检测到已有 JWT 签名密钥，复用: ${key_file}"
        return 0
    fi
    if [[ -e "${key_file}" ]]; then
        warn "检测到空的残留密钥文件，清理后重新生成: ${key_file}"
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

# ------------------------------------------------------------------------------
# Step 5: 创建独立 Docker 固定子网（冲突时自动顺延分配，已有网络则校对子网）
# ------------------------------------------------------------------------------
sync_subnet_env() {
    local cidr="$1" ip="$2"
    SUBNET_CIDR="${cidr}"
    NGINX_STATIC_IP="${ip}"
    GATEWAY_TRUSTED_PROXIES="$(escape_regex_dots "${ip}")"
    set_env_value "${CICD_DIR}/cicd.env" "SUBNET_CIDR" "${SUBNET_CIDR}"
    set_env_value "${CICD_DIR}/cicd.env" "NGINX_STATIC_IP" "${NGINX_STATIC_IP}"
    set_env_value "${CICD_DIR}/cicd.env" "GATEWAY_TRUSTED_PROXIES" "${GATEWAY_TRUSTED_PROXIES}"
    fix_env_permissions "${CICD_DIR}/cicd.env"
}

align_nginx_ip_with_subnet() {
    local subnet="$1"
    if [[ "${subnet}" =~ ^([0-9]+\.[0-9]+\.[0-9]+)\.0/24$ ]]; then
        local prefix="${BASH_REMATCH[1]}"
        if [[ "${NGINX_STATIC_IP}" != "${prefix}."* ]]; then
            local new_ip="${prefix}.10"
            warn "NGINX_STATIC_IP (${NGINX_STATIC_IP}) 与子网 ${subnet} 不匹配，自动同步为 ${new_ip}。"
            sync_subnet_env "${subnet}" "${new_ip}"
        elif [[ "${SUBNET_CIDR}" != "${subnet}" ]]; then
            sync_subnet_env "${subnet}" "${NGINX_STATIC_IP}"
        fi
    fi
}

init_docker_network() {
    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        local actual_subnet
        actual_subnet="$(${SUDO} docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}}{{end}}' "${DOCKER_NETWORK_NAME}" 2>/dev/null || true)"
        log "Docker 网络 [${DOCKER_NETWORK_NAME}] 已存在（子网: ${actual_subnet:-未知}）。"
        if [[ -n "${actual_subnet}" ]]; then
            align_nginx_ip_with_subnet "${actual_subnet}"
        fi
        return 0
    fi

    align_nginx_ip_with_subnet "${SUBNET_CIDR}"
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
            sync_subnet_env "${cidr}" "${ip}"
            log "已自动分配并同步子网 ${SUBNET_CIDR}（Nginx 固定 IP: ${NGINX_STATIC_IP}）。"
            return 0
        fi
    done

    err "无法自动分配可用的 Docker 子网，请手动修改 ${CICD_DIR}/cicd.env 中的 SUBNET_CIDR 后重试。"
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
        if [[ "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
            log "启动内置隔离 PostgreSQL 17 容器 (命名空间: ${NAMESPACE}-app，数据目录: ${RUNTIME_DIR}/data/postgres，对外映射端口: ${POSTGRES_HOST_PORT}->5432)..."
        else
            log "启动内置隔离 PostgreSQL 17 容器 (命名空间: ${NAMESPACE}-app，数据目录: ${RUNTIME_DIR}/data/postgres，端口不对外暴露)..."
        fi
        if compose_app --profile bundled-db up -d --wait baosys-postgres; then
            log "内置 PostgreSQL 已就绪（库: ${DB_NAME}，表结构将由 Flyway 自动初始化）。"
        else
            warn "内置 PostgreSQL 未在超时内报告就绪，请检查日志：docker compose --env-file ${CICD_DIR}/cicd.env -f ${CICD_DIR}/deploy/docker-compose.app.yml logs baosys-postgres"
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
        log "外部数据库 [${DB_NAME}] 创建成功（表结构将由 Flyway 自动初始化）。"
    else
        warn "自动连接并创建数据库 [${DB_NAME}] 失败，请手动确认 PostgreSQL 连通性并创建数据库 ${DB_NAME}。"
    fi
}

# ------------------------------------------------------------------------------
# Step 7: 构建并启动定制 Jenkins 容器
# ------------------------------------------------------------------------------
probe_jenkins_login_code() {
    if command -v curl >/dev/null 2>&1; then
        curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${JENKINS_PORT}/login" || true
    else
        ${SUDO} docker compose \
            --env-file "${CICD_DIR}/cicd.env" \
            -f "${CICD_DIR}/jenkins/docker-compose.jenkins.yml" \
            exec -T baosys-jenkins \
            curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:8080/login" 2>/dev/null || true
    fi
}

deploy_jenkins() {
    local docker_gid
    docker_gid="$(stat -c '%g' /var/run/docker.sock)"
    log "宿主机 docker.sock GID=${docker_gid}，开始构建并启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins)..."

    ${SUDO} env DOCKER_GID="${docker_gid}" docker compose \
        --env-file "${CICD_DIR}/cicd.env" \
        -f "${CICD_DIR}/jenkins/docker-compose.jenkins.yml" \
        up -d --build --force-recreate

    log "等待 Jenkins 服务启动 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local elapsed=0 max_wait=150 code=""
    while [[ ${elapsed} -lt ${max_wait} ]]; do
        code="$(probe_jenkins_login_code)"
        if [[ "${code}" == "200" ]]; then
            log "Jenkins 已就绪！（耗时 ${elapsed}s）"
            return 0
        fi
        sleep 3
        elapsed=$((elapsed + 3))
    done

    err "Jenkins 在 ${max_wait}s 内未就绪，请检查日志：docker compose --env-file ${CICD_DIR}/cicd.env -f ${CICD_DIR}/jenkins/docker-compose.jenkins.yml logs --tail 100"
    exit 1
}

# ------------------------------------------------------------------------------
# Step 8: 触发首个本地版本自动构建与部署（默认启用，原地零复制，不调用 Git）
# ------------------------------------------------------------------------------
get_current_build_stage() {
    local base_url="$1" auth="$2" build_num="$3" wf_json stage_name=""
    wf_json="$(curl -s -u "${auth}" "${base_url}/job/baosys-deploy/${build_num}/wfapi/describe" 2>/dev/null || true)"
    stage_name="$(printf '%s' "${wf_json}" | sed -n 's/.*"name"[[:space:]]*:[[:space:]]*"\([^"]*\)"[^{}]*"status"[[:space:]]*:[[:space:]]*"IN_PROGRESS".*/\1/p' | tail -n 1 || true)"
    printf '%s' "${stage_name}"
}

trigger_initial_local_build() {
    if [[ "${INITIAL_LOCAL_BUILD}" != "true" ]]; then
        INITIAL_BUILD_STATUS="已跳过（INITIAL_LOCAL_BUILD=false 或 --no-initial-build）"
        log "已跳过首个本地版本自动构建。"
        return 0
    fi
    if [[ "${DEFAULT_SOURCE_MODE}" != "local" ]]; then
        INITIAL_BUILD_STATUS="已跳过（当前 DEFAULT_SOURCE_MODE=${DEFAULT_SOURCE_MODE}）"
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
        warn "宿主机未安装 curl，请登录 Jenkins 后手动触发 baosys-deploy（默认即 local 模式）。"
        return 0
    fi

    local base_url="http://127.0.0.1:${JENKINS_PORT}"
    local auth="${JENKINS_ADMIN_USER}:${JENKINS_ADMIN_PASSWORD}"
    local cookie_jar headers_file
    cookie_jar="$(mktemp)"
    headers_file="$(mktemp)"
    cleanup_trigger_tmp() { rm -f "${cookie_jar}" "${headers_file}"; }

    log "等待 Jenkins 流水线 baosys-deploy 初始化就绪..."
    local elapsed=0 job_code=""
    while [[ ${elapsed} -lt 60 ]]; do
        job_code="$(curl -s -o /dev/null -w '%{http_code}' -u "${auth}" "${base_url}/job/baosys-deploy/api/json" || true)"
        if [[ "${job_code}" == "200" ]]; then
            break
        fi
        sleep 2
        elapsed=$((elapsed + 2))
    done
    if [[ "${job_code}" != "200" ]]; then
        cleanup_trigger_tmp
        INITIAL_BUILD_STATUS="自动触发失败（baosys-deploy 未就绪，HTTP ${job_code}）"
        warn "等待 baosys-deploy 就绪超时，请登录 Jenkins 后手动触发构建。"
        return 0
    fi

    local crumb_json crumb_field="" crumb_val=""
    crumb_json="$(curl -s -c "${cookie_jar}" -u "${auth}" "${base_url}/crumbIssuer/api/json" || true)"
    crumb_field="$(printf '%s' "${crumb_json}" | sed -n 's/.*"crumbRequestField"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')"
    crumb_val="$(printf '%s' "${crumb_json}" | sed -n 's/.*"crumb"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')"

    local curl_args=(-sS -D "${headers_file}" -o /dev/null -w '%{http_code}' -b "${cookie_jar}" -u "${auth}")
    if [[ -n "${crumb_field}" && -n "${crumb_val}" ]]; then
        curl_args+=(-H "${crumb_field}: ${crumb_val}")
    fi

    log "自动触发首个本地版本构建与部署（baosys-deploy, SOURCE_MODE=local）..."
    local trigger_code
    trigger_code="$(curl "${curl_args[@]}" -X POST "${base_url}/job/baosys-deploy/buildWithParameters" \
        --data-urlencode "SOURCE_MODE=local" \
        --data-urlencode "ACTION=build-and-deploy" \
        --data-urlencode "SKIP_TESTS=true" \
        --data-urlencode "FORCE_REBUILD=true" || true)"

    local queue_loc=""
    queue_loc="$(grep -i '^Location:' "${headers_file}" | tail -n 1 | awk '{print $2}' | tr -d '\r\n' || true)"

    if [[ "${trigger_code}" != "201" && "${trigger_code}" != "200" ]]; then
        cleanup_trigger_tmp
        INITIAL_BUILD_STATUS="自动触发失败（HTTP ${trigger_code}，请登录 Jenkins 手动触发）"
        warn "自动触发 baosys-deploy 返回 HTTP ${trigger_code}，请登录 Jenkins 手动触发构建。"
        return 0
    fi

    # 转换队列地址为本机地址并获取构建号（兼容绝对 URL 与相对路径）
    local queue_api="" build_num="" queue_cancelled="false"
    if [[ -n "${queue_loc}" ]]; then
        local queue_path="${queue_loc#*://*/}"
        queue_path="${queue_path#/}"
        queue_api="${base_url}/${queue_path%/}/api/json"
        elapsed=0
        while [[ ${elapsed} -lt 60 ]]; do
            local q_json
            q_json="$(curl -s -u "${auth}" "${queue_api}" || true)"
            if printf '%s' "${q_json}" | grep -Eq '"cancelled"[[:space:]]*:[[:space:]]*true'; then
                queue_cancelled="true"
                break
            fi
            build_num="$(printf '%s' "${q_json}" | sed -n 's/.*"executable"[[:space:]]*:[[:space:]]*{[^}]*"number"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p')"
            if [[ -n "${build_num}" ]]; then
                break
            fi
            sleep 2
            elapsed=$((elapsed + 2))
        done
    fi

    if [[ "${queue_cancelled}" == "true" ]]; then
        cleanup_trigger_tmp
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
        cleanup_trigger_tmp
        INITIAL_BUILD_STATUS="已触发后台构建（查看进度: ${INITIAL_BUILD_URL}）"
        return 0
    fi

    log "正在等待首个本地版本构建与部署完成（首次下载依赖可能需要 3~8 分钟；按 Ctrl+C 仅退出等待，不影响 Jenkins 后台继续构建）..."
    local interrupted="false"
    trap 'interrupted="true"' INT

    local build_elapsed=0 max_build_wait=1800 build_result=""
    while [[ ${build_elapsed} -lt ${max_build_wait} && "${interrupted}" == "false" ]]; do
        local b_json building
        b_json="$(curl -s -u "${auth}" "${base_url}/job/baosys-deploy/${build_num}/api/json?tree=building,result,displayName" || true)"
        building="$(printf '%s' "${b_json}" | sed -n 's/.*"building"[[:space:]]*:[[:space:]]*\([a-z]*\).*/\1/p')"
        build_result="$(printf '%s' "${b_json}" | sed -n 's/.*"result"[[:space:]]*:[[:space:]]*"\([A-Z_]*\)".*/\1/p')"
        if [[ "${building}" == "false" && -n "${build_result}" ]]; then
            break
        fi
        if (( build_elapsed > 0 && build_elapsed % 30 == 0 )); then
            local cur_stage=""
            cur_stage="$(get_current_build_stage "${base_url}" "${auth}" "${build_num}")"
            if [[ -n "${cur_stage}" ]]; then
                log "首个本地版本构建进行中（已耗时 ${build_elapsed}s，当前阶段: ${cur_stage}）... 日志: ${INITIAL_BUILD_URL}"
            else
                log "首个本地版本构建进行中（已耗时 ${build_elapsed}s）... 日志: ${INITIAL_BUILD_URL}"
            fi
        fi
        sleep 5 || true
        build_elapsed=$((build_elapsed + 5))
    done

    trap - INT
    cleanup_trigger_tmp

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
        warn "等待首个本地版本构建超过 ${max_build_wait}s，请前往 Jenkins 页面查看实时进度：${INITIAL_BUILD_URL}"
        INITIAL_BUILD_STATUS="等待超时，仍在执行（#${build_num}，${INITIAL_BUILD_URL}）"
    fi
}

# ------------------------------------------------------------------------------
# Step 9: 输出部署摘要
# ------------------------------------------------------------------------------
print_summary() {
    local git_repo_display="${GIT_REPO_URL:-（未配置，当前为纯本地构建模式）}"
    local app_entry_origin="${APP_PUBLIC_ORIGIN:-$(compute_public_origin "${SERVER_HOST}" "${APP_HTTP_PORT}")}"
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
     更新本地代码发版 : 直接覆盖更新 ${LOCAL_SOURCE_DIR} 后，在 Jenkins 点击 Build（默认 local）即可，无需重跑安装脚本

  3. 远程仓库与自动监控 :
     仓库地址 / 分支  : ${git_repo_display} (${WATCH_BRANCH})
     触发模式 / 周期  : ${TRIGGER_MODE}（轮询: ${POLL_SCM_CRON}）
     配置文件         : ${CICD_DIR}/cicd.env
     说明             : Webhook 推送与定时轮询触发时会自动切换为 git 模式拉取远端新代码；手动点击 Build 默认使用 local 模式。
EOF
    if [[ -n "${GIT_REPO_URL:-}" && ( "${TRIGGER_MODE}" == "both" || "${TRIGGER_MODE}" == "webhook" ) ]]; then
        cat <<EOF

  4. Webhook 推送触发（支持 Gitea/Gitee/GitHub/GitLab）:
     目标 URL         : http://${SERVER_HOST}:${JENKINS_PORT}/generic-webhook-trigger/invoke?token=${WEBHOOK_TOKEN}
     方法 / 类型      : POST | application/json | 触发事件: Push
     提示             : 无公网 IP 时无需配置 Webhook，定时轮询会自动触发。
EOF
    fi
    local pg_expose_display="未对外暴露"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        pg_expose_display="已对外映射 ${SERVER_HOST}:${POSTGRES_HOST_PORT} -> 5432"
    elif [[ "${BUNDLED_POSTGRES}" != "true" ]]; then
        pg_expose_display="外部数据库"
    fi
    cat <<EOF

  5. 应用统一访问入口（Nginx 路由）:
     Manager 管理端   : ${app_entry_origin}/baosys-manager/
     初始管理员账号   : ${DEFAULT_ADMIN_USERNAME} / ${DEFAULT_ADMIN_PASSWORD}
     数据库           : BUNDLED_POSTGRES=${BUNDLED_POSTGRES} (${DB_HOST}:${DB_PORT}/${DB_NAME}, schema: ${MANAGER_DB_SCHEMA}, 端口: ${pg_expose_display})
     子系统路由目录   : ${CICD_DIR}/deploy/nginx/subsystems/
================================================================================
EOF
}

main() {
    precheck
    ensure_docker
    init_runtime
    load_and_validate_env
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
