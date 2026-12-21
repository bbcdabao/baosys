#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD 基础设施与 Jenkins 一键安装 / 更新脚本
# 职责：安装与维护 Docker、隔离网络、JWT 密钥、PostgreSQL 与 Jenkins 流水线；
#       首个应用版本（默认 SOURCE_MODE=local）由用户在 Jenkins 页面手动触发。
# 用法：编辑同目录 cicd.env，然后无参执行 sudo bash cicd/install-cicd.sh
# ==============================================================================
set -Eeuo pipefail

CICD_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
DEFAULT_REPO_ROOT="$(cd -- "${CICD_DIR}/.." && pwd -P)"
RUNTIME_DIR="${CICD_DIR}/runtime"
ENV_FILE="${CICD_DIR}/cicd.env"

HAS_LOCAL_SOURCE="false"
AUTO_ORIGIN_USED="false"
HOST_SSH_DIR=""
DETECTED_GIT_URL=""
DETECTED_GIT_BRANCH=""

log()  { echo -e "\033[1;32m[BAOSYS-CICD]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[1;31m[ERROR]\033[0m $*" >&2; }

if [[ $# -gt 0 ]]; then
    case "$1" in
        -h|--help)
            cat <<'EOF'
BaoSys 单机 CI/CD 基础设施与 Jenkins 一键安装 / 更新脚本

用法：
  1. 复制并修改配置：cp cicd/cicd.env.example cicd/cicd.env && vi cicd/cicd.env
  2. 原地安装/更新（无参执行）：sudo bash cicd/install-cicd.sh
  3. 完成后登录 Jenkins，在 baosys-deploy 中手动触发首个版本部署（默认 SOURCE_MODE=local）。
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
# 工具函数
# ==============================================================================
cat_files() { ${SUDO} cat "$@"; }

calc_hash() {
    if command -v sha256sum >/dev/null 2>&1; then sha256sum | awk '{print $1}'; else cksum | awk '{print $1 "-" $2}'; fi
}

read_state()  { [[ -f "$1" ]] && cat_files "$1" 2>/dev/null | tr -d '\r\n' || true; }
write_state() { printf '%s\n' "$2" | ${SUDO} tee "$1" >/dev/null; ${SUDO} chown 1000:1000 "$1"; }

read_env_value() {
    local file="$1" key="$2" val=""
    [[ -r "${file}" ]] || return 0
    val="$(grep -E "^[[:space:]]*${key}=" "${file}" 2>/dev/null | tail -n 1 | cut -d'=' -f2- | tr -d '\r' || true)"
    if [[ "${val}" =~ ^\"(.*)\"$ || "${val}" =~ ^\'(.*)\'$ ]]; then
        val="${BASH_REMATCH[1]}"
    fi
    printf '%s' "${val}"
}

load_env_file() {
    local line key val
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line%$'\r'}"
        [[ "${line}" =~ ^[[:space:]]*(#|$) ]] && continue
        if [[ "${line}" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            key="${BASH_REMATCH[2]}"
            val="${BASH_REMATCH[3]}"
            [[ "${val}" =~ ^\"(.*)\"$ || "${val}" =~ ^\'(.*)\'$ ]] && val="${BASH_REMATCH[1]}"
            export "${key}=${val}"
        fi
    done < <(cat_files "$1")
}

set_env_value() {
    local file="$1" key="$2" val="$3" escaped
    escaped="$(printf '%s' "${val}" | sed 's/[&|\\]/\\&/g')"
    if ${SUDO} grep -qE "^[[:space:]]*${key}=" "${file}"; then
        ${SUDO} sed -i -E "s|^[[:space:]]*${key}=.*|${key}=${escaped}|" "${file}"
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
        cur="${prefix}$(set +o pipefail; if command -v openssl >/dev/null 2>&1; then openssl rand -base64 64 | tr -dc 'A-Za-z0-9' | head -c "${len}"; else LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c "${len}"; fi)${suffix}"
        printf -v "${key}" '%s' "${cur}"
        export "${key}"
        set_env_value "${file}" "${key}" "${cur}"
        log "已自动生成随机 ${key} 并写入 ${file}"
    fi
}

sanitize_namespace() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9_-]+/-/g; s/^[^a-z0-9]+//; s/[-_]+$//'; }

trim_str() { printf '%s' "$1" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'; }

is_ssh_git_url() {
    [[ "$1" =~ ^ssh://[^[:space:]]+/.+$ ]] || [[ "$1" != *"://"* && "$1" =~ ^([A-Za-z0-9._-]+@)?[A-Za-z0-9._-]+:[^[:space:]]+$ ]]
}

detect_local_git_info() {
    local git_dir="${1}/.git" head_line=""
    DETECTED_GIT_URL=""
    DETECTED_GIT_BRANCH=""
    ${SUDO} test -f "${git_dir}/HEAD" && ${SUDO} test -f "${git_dir}/config" || return 1

    head_line="$(cat_files "${git_dir}/HEAD" 2>/dev/null | tr -d '\r\n' || true)"
    [[ "${head_line}" == "ref: refs/heads/"* ]] || return 1
    DETECTED_GIT_BRANCH="$(trim_str "${head_line#ref: refs/heads/}")"

    DETECTED_GIT_URL="$(cat_files "${git_dir}/config" 2>/dev/null | awk '
        /^[[:space:]]*\[remote[[:space:]]+"origin"\][[:space:]]*$/ { in_origin=1; next }
        /^[[:space:]]*\[/ { in_origin=0; next }
        in_origin && /^[[:space:]]*url[[:space:]]*=/ {
            sub(/^[[:space:]]*url[[:space:]]*=[[:space:]]*/, ""); gsub(/\r$/, ""); sub(/[[:space:]]+$/, "")
            print; exit
        }
    ' || true)"
    DETECTED_GIT_URL="$(trim_str "${DETECTED_GIT_URL}")"
    [[ -n "${DETECTED_GIT_URL}" && -n "${DETECTED_GIT_BRANCH}" ]]
}

find_host_ssh_dir() {
    local candidates=() dir f sudo_home=""
    HOST_SSH_DIR=""
    if [[ -n "${SUDO_USER:-}" && "${SUDO_USER}" != "root" ]]; then
        sudo_home="$(getent passwd "${SUDO_USER}" 2>/dev/null | cut -d: -f6 || true)"
        if [[ -n "${sudo_home}" ]]; then candidates+=("${sudo_home}/.ssh"); fi
    fi
    if [[ -n "${HOME:-}" ]]; then candidates+=("${HOME}/.ssh"); fi
    candidates+=("/root/.ssh")

    for dir in "${candidates[@]}"; do
        ${SUDO} test -d "${dir}" || continue
        while IFS= read -r -d '' f; do
            if ${SUDO} grep -qE '^-----BEGIN ([A-Z0-9 ]+ )?PRIVATE KEY-----' "${f}" 2>/dev/null; then
                HOST_SSH_DIR="${dir}"
                return 0
            fi
        done < <(${SUDO} find "${dir}" -maxdepth 1 -type f ! -name '*.pub' ! -name 'known_hosts*' ! -name 'config' ! -name 'authorized_keys*' -print0 2>/dev/null || true)
    done
    return 1
}

sync_and_verify_git_ssh() {
    local ssh_dest="${RUNTIME_DIR}/data/ssh" f base escaped_src
    ${SUDO} mkdir -p "${ssh_dest}"
    ${SUDO} chmod 700 "${ssh_dest}"

    if ! find_host_ssh_dir; then
        if [[ "${TRIGGER_MODE}" == "manual" ]]; then
            ${SUDO} chown -R 1000:1000 "${ssh_dest}"
            return 0
        fi
        err "TRIGGER_MODE=${TRIGGER_MODE} 仅支持 SSH 密钥认证，但在宿主机 ~/.ssh 中未检测到有效私钥。请先配置无口令 SSH 密钥，或将 TRIGGER_MODE 设为 manual。"
        exit 1
    fi

    log "同步宿主机 SSH 密钥 (${HOST_SSH_DIR}) 至 Jenkins 目录 (${ssh_dest})..."
    ${SUDO} find "${ssh_dest}" -mindepth 1 -maxdepth 1 -exec rm -rf {} +
    while IFS= read -r -d '' f; do
        base="$(basename -- "${f}")"
        case "${base}" in
            config|known_hosts|*.pub)
                ${SUDO} cp -f "${f}" "${ssh_dest}/${base}"
                ;;
            authorized_keys*) ;;
            *)
                if ${SUDO} grep -qE '^-----BEGIN ([A-Z0-9 ]+ )?PRIVATE KEY-----' "${f}" 2>/dev/null; then
                    ${SUDO} cp -f "${f}" "${ssh_dest}/${base}"
                fi
                ;;
        esac
    done < <(${SUDO} find "${HOST_SSH_DIR}" -maxdepth 1 -type f -print0 2>/dev/null || true)

    if ${SUDO} test -f "${ssh_dest}/config"; then
        escaped_src="$(printf '%s' "${HOST_SSH_DIR}" | sed 's/[&|\\]/\\&/g')"
        ${SUDO} sed -i -E "s|${escaped_src}/|~/.ssh/|g" "${ssh_dest}/config"
    fi

    # 先以 root 属主赋权供宿主机 OpenSSH 校验，通过后再切回 Jenkins (UID 1000)
    ${SUDO} chown -R 0:0 "${ssh_dest}"
    ${SUDO} chmod 700 "${ssh_dest}"
    while IFS= read -r -d '' f; do
        case "$(basename -- "${f}")" in
            *.pub|known_hosts) ${SUDO} chmod 644 "${f}" ;;
            *)                 ${SUDO} chmod 600 "${f}" ;;
        esac
    done < <(${SUDO} find "${ssh_dest}" -maxdepth 1 -type f -print0 2>/dev/null || true)

    if [[ "${TRIGGER_MODE}" != "manual" ]]; then
        if ! command -v git >/dev/null 2>&1 || ! command -v ssh >/dev/null 2>&1; then
            ${SUDO} chown -R 1000:1000 "${ssh_dest}"
            err "TRIGGER_MODE=${TRIGGER_MODE} 需校验 Git SSH 连通性，但宿主机缺少 git 或 ssh 命令，请先安装后重试。"
            exit 1
        fi
        local tmp_home ls_out=""
        tmp_home="$(${SUDO} mktemp -d)"
        ${SUDO} ln -s "${ssh_dest}" "${tmp_home}/.ssh"
        log "校验 Git 仓库 SSH 连通性与分支权限: ${GIT_REPO_URL} (${WATCH_BRANCH})..."
        if ! ls_out="$(${SUDO} env HOME="${tmp_home}" GIT_TERMINAL_PROMPT=0 \
            GIT_SSH_COMMAND="ssh -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=accept-new" \
            git ls-remote --exit-code --heads "${GIT_REPO_URL}" "refs/heads/${WATCH_BRANCH}" 2>&1)"; then
            ${SUDO} rm -rf "${tmp_home}"
            ${SUDO} chown -R 1000:1000 "${ssh_dest}"
            err "Git 仓库 SSH 连通性或分支权限校验失败（${GIT_REPO_URL} / ${WATCH_BRANCH}）：${ls_out}"
            err "请确认宿主机已配置无口令 SSH 密钥且有该分支读权限，或将 TRIGGER_MODE 设为 manual。"
            exit 1
        fi
        ${SUDO} rm -rf "${tmp_home}"
        if ${SUDO} test -f "${ssh_dest}/known_hosts"; then ${SUDO} chmod 644 "${ssh_dest}/known_hosts"; fi
        log "Git 仓库 SSH 连通性与分支 [${WATCH_BRANCH}] 权限校验通过。"
    fi

    ${SUDO} chown -R 1000:1000 "${ssh_dest}"
}

require_enum() {
    local name="$1" allowed="$2" val="${!1:-}"
    [[ "${val}" =~ ^(${allowed})$ ]] || { err "${name} 仅支持 ${allowed//|/ / }，当前值: ${val}"; exit 1; }
}

validate_port() {
    if [[ ! "$1" =~ ^[0-9]+$ ]] || (( $1 < 1 || $1 > 65535 )); then
        err "$2 必须是 1~65535 之间的整数端口，当前值: $1"; exit 1
    fi
}

detect_host_ip() {
    local ip=""
    if command -v ip >/dev/null 2>&1; then
        ip="$(ip route get 1.1.1.1 2>/dev/null | awk '{for (i = 1; i <= NF; i++) if ($i == "src") {print $(i + 1); exit}}' || true)"
    fi
    if [[ -z "${ip}" ]] && command -v hostname >/dev/null 2>&1; then
        ip="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
    fi
    printf '%s' "${ip}"
}

check_port_available() {
    local port="$1" label="$2" project="$3" listening="false"
    if command -v ss >/dev/null 2>&1; then
        ss -tln 2>/dev/null | awk 'NR>1 {print $4}' | grep -qE "(^|:)${port}$" && listening="true"
    elif command -v netstat >/dev/null 2>&1; then
        netstat -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$" && listening="true"
    elif command -v lsof >/dev/null 2>&1; then
        lsof -nP -iTCP:"${port}" -sTCP:LISTEN >/dev/null 2>&1 && listening="true"
    elif (exec 3<>"/dev/tcp/127.0.0.1/${port}") 2>/dev/null; then
        listening="true"
    fi
    [[ "${listening}" != "true" ]] && return 0

    if command -v docker >/dev/null 2>&1 \
        && ${SUDO} docker ps --filter "label=com.docker.compose.project=${project}" --format '{{.Ports}}' 2>/dev/null | grep -qE ":${port}->"; then
        warn "端口 ${port} (${label}) 正由当前实例 [${project}] 占用，更新时将自动复用/重建。"
        return 0
    fi
    err "端口 ${port} (${label}) 已被其他进程占用，安装已中止！请释放端口或在 ${ENV_FILE} 中修改 ${label}。"
    exit 1
}

pkg_install() {
    if command -v apt-get >/dev/null 2>&1; then ${SUDO} apt-get update -y && ${SUDO} apt-get install -y "$@"
    elif command -v dnf >/dev/null 2>&1; then ${SUDO} dnf install -y "$@"
    elif command -v yum >/dev/null 2>&1; then ${SUDO} yum install -y "$@"
    else return 1; fi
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

# ==============================================================================
# Step 1: 读取 cicd.env、补全默认值、校验配置与端口预检
# ==============================================================================
load_and_check_config() {
    if [[ ! -f "${ENV_FILE}" ]]; then
        err "未找到配置文件: ${ENV_FILE}。请先复制模板：cp ${CICD_DIR}/cicd.env.example ${ENV_FILE}"
        exit 1
    fi

    # 仅转换含 CRLF 的配置文件，避免无条件重写破坏文件属主与构建缓存
    local crlf_files=() f
    while IFS= read -r -d '' f; do crlf_files+=("${f}"); done < <(
        LC_ALL=C grep -IlZr $'\r' "${CICD_DIR}/jenkins" "${CICD_DIR}/deploy" "${CICD_DIR}/pipeline" "${CICD_DIR}/scripts" "${ENV_FILE}" 2>/dev/null || true
    )
    if [[ ${#crlf_files[@]} -gt 0 ]]; then
        log "检测到 ${#crlf_files[@]} 个含 CRLF 行尾的配置文件，自动转换为 LF..."
        ${SUDO} sed -i 's/\r$//' "${crlf_files[@]}"
    fi

    local script_cicd_dir="${CICD_DIR}"
    load_env_file "${ENV_FILE}"
    CICD_DIR="${script_cicd_dir}"

    # 1. 命名空间与默认值
    local default_ns
    if [[ "$(basename "${CICD_DIR}")" == "cicd" && "$(basename "${DEFAULT_REPO_ROOT}")" != "/" ]]; then
        default_ns="$(sanitize_namespace "$(basename "${DEFAULT_REPO_ROOT}")")"
    else
        default_ns="$(sanitize_namespace "$(basename "${CICD_DIR}")")"
    fi
    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-${default_ns}}")"
    [[ -n "${NAMESPACE}" ]] || { err "无法从 [${CICD_DIR}] 推导命名空间，请在 ${ENV_FILE} 中指定 NAMESPACE。"; exit 1; }
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"

    JENKINS_PORT="${JENKINS_PORT:-20000}"            APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
    POSTGRES_HOST_PORT="${POSTGRES_HOST_PORT:-5432}" BUNDLED_POSTGRES="${BUNDLED_POSTGRES:-true}"
    EXPOSE_POSTGRES_PORT="${EXPOSE_POSTGRES_PORT:-false}" SKIP_DB_INIT="${SKIP_DB_INIT:-false}"
    DEFAULT_SOURCE_MODE="${DEFAULT_SOURCE_MODE:-local}"
    POLL_SCM_CRON="${POLL_SCM_CRON:-H/30 * * * *}"
    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"         SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}" JENKINS_ADMIN_USER="${JENKINS_ADMIN_USER:-admin}"
    DB_NAME="${DB_NAME:-baosys_db}"                  DB_USERNAME="${DB_USERNAME:-baosys}"
    DB_PORT="${DB_PORT:-5432}"                       MANAGER_DB_SCHEMA="${MANAGER_DB_SCHEMA:-manager}"
    DEFAULT_ADMIN_USERNAME="${DEFAULT_ADMIN_USERNAME:-admin}"
    MAVEN_JDK_IMAGE="${MAVEN_JDK_IMAGE:-maven:3.9-eclipse-temurin-25}"
    DOCKER_CLI_IMAGE="${DOCKER_CLI_IMAGE:-docker:27-cli}"
    ENABLE_AI="${ENABLE_AI:-false}"
    JENKINS_IMAGE="${JENKINS_IMAGE:-jenkins/jenkins:lts-jdk21}"
    if [[ "${ENABLE_AI}" == "true" ]]; then
        POSTGRES_IMAGE="${POSTGRES_IMAGE:-pgvector/pgvector:pg17}"
    else
        POSTGRES_IMAGE="${POSTGRES_IMAGE:-postgres:17-alpine}"
    fi

    GIT_REPO_URL="$(trim_str "${GIT_REPO_URL:-}")"
    WATCH_BRANCH="$(trim_str "${WATCH_BRANCH:-}")"
    TRIGGER_MODE="$(trim_str "${TRIGGER_MODE:-}")"

    require_enum DEFAULT_SOURCE_MODE  "local|git"
    require_enum BUNDLED_POSTGRES     "true|false"
    require_enum EXPOSE_POSTGRES_PORT "true|false"
    require_enum SKIP_DB_INIT         "true|false"
    require_enum USE_CN_MIRRORS       "true|false"

    # 2. 探测本地源码目录（显式填错直接报错，留空则自动探测上级目录）
    local raw_src="${LOCAL_SOURCE_DIR:-}" src_dir="${DEFAULT_REPO_ROOT}" explicit_src="false"
    if [[ -n "${raw_src}" && "${raw_src}" != "${RUNTIME_DIR}/empty-source" ]]; then
        explicit_src="true"
        src_dir="${raw_src}"
    fi
    if [[ -d "${src_dir}" ]]; then src_dir="$(cd -- "${src_dir}" && pwd -P)"; else src_dir="${src_dir%/}"; fi

    if [[ -f "${src_dir}/pom.xml" && -d "${src_dir}/baosys-manager" ]]; then
        HAS_LOCAL_SOURCE="true"
        LOCAL_SOURCE_DIR="${src_dir}"
        log "已检测到本地工程源码目录（挂载原地构建，零复制）: ${LOCAL_SOURCE_DIR}"
    elif [[ "${explicit_src}" == "true" ]]; then
        err "指定的 LOCAL_SOURCE_DIR [${raw_src}] 不存在或缺少 pom.xml / baosys-manager，请修正 ${ENV_FILE} 或留空。"
        exit 1
    else
        HAS_LOCAL_SOURCE="false"
        LOCAL_SOURCE_DIR="${RUNTIME_DIR}/empty-source"
        warn "上级目录 [${src_dir}] 未包含完整 BaoSys 源码，仅支持 git 模式。"
    fi

    # 3. 确定 GIT_REPO_URL 与 WATCH_BRANCH（要么都配，要么都留空自动检测），再按 TRIGGER_MODE 校验
    if [[ "${GIT_REPO_URL}" == *"your-org"* || "${GIT_REPO_URL}" == *"CHANGE_ME"* ]]; then
        GIT_REPO_URL=""
    fi
    if [[ -n "${GIT_REPO_URL}" && -z "${WATCH_BRANCH}" ]] || [[ -z "${GIT_REPO_URL}" && -n "${WATCH_BRANCH}" ]]; then
        err "GIT_REPO_URL 与 WATCH_BRANCH 必须同时配置，或同时留空以启用自动检测。"
        exit 1
    elif [[ -z "${GIT_REPO_URL}" && -z "${WATCH_BRANCH}" ]]; then
        if [[ "${HAS_LOCAL_SOURCE}" == "true" ]] && detect_local_git_info "${LOCAL_SOURCE_DIR}"; then
            GIT_REPO_URL="${DETECTED_GIT_URL}"
            WATCH_BRANCH="${DETECTED_GIT_BRANCH}"
            log "已自动检测到当前工程 Git 仓库与分支: ${GIT_REPO_URL} (${WATCH_BRANCH})"
        else
            warn "未能从当前工程自动获取 Git 仓库与分支，GIT_REPO_URL 与 WATCH_BRANCH 保持为空。"
        fi
    fi

    if [[ -z "${TRIGGER_MODE}" ]]; then
        TRIGGER_MODE="manual"
        log "TRIGGER_MODE 未配置，自动设为 manual。"
    fi
    require_enum TRIGGER_MODE "both|webhook|poll|manual"

    if [[ "${TRIGGER_MODE}" == "manual" ]]; then
        log "TRIGGER_MODE=manual：跳过 Git 仓库连通性与 SSH 权限校验。"
        if [[ "${HAS_LOCAL_SOURCE}" == "false" && -z "${GIT_REPO_URL}" ]]; then
            err "未检测到本地源码且未配置 GIT_REPO_URL，无法执行构建。"
            exit 1
        elif [[ "${DEFAULT_SOURCE_MODE}" == "git" && -z "${GIT_REPO_URL}" ]]; then
            err "DEFAULT_SOURCE_MODE=git 但未配置 GIT_REPO_URL。"
            exit 1
        fi
    else
        if [[ -z "${GIT_REPO_URL}" || -z "${WATCH_BRANCH}" ]]; then
            err "TRIGGER_MODE=${TRIGGER_MODE} 要求 GIT_REPO_URL 与 WATCH_BRANCH 必须都已配置（或将 TRIGGER_MODE 设为 manual）。"
            exit 1
        fi
        if ! is_ssh_git_url "${GIT_REPO_URL}"; then
            err "TRIGGER_MODE=${TRIGGER_MODE} 仅支持 SSH 仓库地址（git@host:org/repo.git 或 ssh://...），当前值: ${GIT_REPO_URL}"
            exit 1
        fi
    fi
    if [[ "${HAS_LOCAL_SOURCE}" == "false" && "${DEFAULT_SOURCE_MODE}" == "local" ]]; then
        warn "未检测到本地源码，自动将 DEFAULT_SOURCE_MODE 调整为 git。"
        DEFAULT_SOURCE_MODE="git"
    fi

    # 4. 探测本机地址并同步公开 Origin（改 IP/端口自动跟随，自定义域名保留不变）
    if [[ -z "${SERVER_HOST:-}" || "${SERVER_HOST}" == "CHANGE_ME" ]]; then
        SERVER_HOST="$(detect_host_ip)"
        if [[ -z "${SERVER_HOST}" ]]; then
            SERVER_HOST="127.0.0.1"
            warn "未能自动探测本机 IP，暂设为 127.0.0.1，请按需修改 ${ENV_FILE} 中的 SERVER_HOST。"
        else
            log "自动探测到本机地址 SERVER_HOST=${SERVER_HOST}"
        fi
    fi
    local default_origin="http://${SERVER_HOST}:${APP_HTTP_PORT}"
    [[ "${APP_HTTP_PORT}" == "80" ]] && default_origin="http://${SERVER_HOST}"
    local escaped_host prev_auto_origin
    escaped_host="$(printf '%s' "${SERVER_HOST}" | sed 's/\./\\./g')"
    prev_auto_origin="$(read_state "${RUNTIME_DIR}/state/auto-origin.state")"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN:-}"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN%/}"
    if [[ -z "${APP_PUBLIC_ORIGIN}" \
        || ( -n "${prev_auto_origin}" && "${APP_PUBLIC_ORIGIN}" == "${prev_auto_origin}" ) \
        || "${APP_PUBLIC_ORIGIN}" =~ ^http://${escaped_host}(:[0-9]+)?$ ]]; then
        APP_PUBLIC_ORIGIN="${default_origin}"
        AUTO_ORIGIN_USED="true"
    fi

    # 5. 内置数据库强制对齐容器主机名与端口
    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ -n "${DB_HOST:-}" && "${DB_HOST}" != "baosys-postgres" && "${DB_HOST}" != "127.0.0.1" && "${DB_HOST}" != "localhost" ]]; then
            warn "当前启用内置 PostgreSQL，自动将 DB_HOST 从 [${DB_HOST}] 重置为 baosys-postgres。"
        fi
        DB_HOST="baosys-postgres"
        DB_PORT="5432"
    fi

    # 6. 前置端口校验与占用检测
    validate_port "${JENKINS_PORT}" "JENKINS_PORT"
    validate_port "${APP_HTTP_PORT}" "APP_HTTP_PORT"
    [[ "${JENKINS_PORT}" != "${APP_HTTP_PORT}" ]] || { err "JENKINS_PORT 与 APP_HTTP_PORT 不能相同 (${JENKINS_PORT})。"; exit 1; }
    log "CI/CD 运行目录: ${CICD_DIR} | Docker 命名空间: ${NAMESPACE}"
    check_port_available "${JENKINS_PORT}" "JENKINS_PORT" "${NAMESPACE}-jenkins"
    check_port_available "${APP_HTTP_PORT}" "APP_HTTP_PORT" "${NAMESPACE}-app"

    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        validate_port "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT"
        if [[ "${POSTGRES_HOST_PORT}" == "${JENKINS_PORT}" || "${POSTGRES_HOST_PORT}" == "${APP_HTTP_PORT}" ]]; then
            err "POSTGRES_HOST_PORT (${POSTGRES_HOST_PORT}) 不能与 JENKINS_PORT 或 APP_HTTP_PORT 相同。"; exit 1
        fi
        check_port_available "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT" "${NAMESPACE}-app"
        log "前置端口检测通过：JENKINS=${JENKINS_PORT}, APP=${APP_HTTP_PORT}, PG=${POSTGRES_HOST_PORT}（对外暴露）。"
    else
        log "前置端口检测通过：JENKINS=${JENKINS_PORT}, APP=${APP_HTTP_PORT}（PostgreSQL 不对外暴露）。"
    fi
}

# ==============================================================================
# Step 2: 检测并安装 Docker、Docker Compose v2 与 curl
# ==============================================================================
install_docker_cn() {
    local pkgs=(docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin)
    local os_id="" codename="" mirror base distro pm
    os_id="$(read_env_value /etc/os-release ID | tr '[:upper:]' '[:lower:]')"
    codename="$(read_env_value /etc/os-release VERSION_CODENAME)"
    [[ -n "${codename}" ]] || codename="$(read_env_value /etc/os-release UBUNTU_CODENAME)"

    if command -v apt-get >/dev/null 2>&1 && [[ "${os_id}" =~ ^(ubuntu|debian)$ && -n "${codename}" ]]; then
        ${SUDO} apt-get update -y && ${SUDO} env DEBIAN_FRONTEND=noninteractive apt-get install -y ca-certificates curl gnupg || return 1
        ${SUDO} install -m 0755 -d /etc/apt/keyrings
        local arch
        arch="$(dpkg --print-architecture)"
        for mirror in "https://mirrors.aliyun.com/docker-ce/linux" "https://mirrors.tuna.tsinghua.edu.cn/docker-ce/linux"; do
            base="${mirror}/${os_id}"
            log "使用国内源安装 Docker CE (${base})..."
            if curl -fsSL --connect-timeout 15 --max-time 60 "${base}/gpg" | ${SUDO} gpg --dearmor --yes -o /etc/apt/keyrings/docker.gpg \
                && ${SUDO} chmod a+r /etc/apt/keyrings/docker.gpg \
                && printf 'deb [arch=%s signed-by=/etc/apt/keyrings/docker.gpg] %s %s stable\n' "${arch}" "${base}" "${codename}" | ${SUDO} tee /etc/apt/sources.list.d/docker.list >/dev/null \
                && ${SUDO} apt-get update -y \
                && ${SUDO} env DEBIAN_FRONTEND=noninteractive apt-get install -y "${pkgs[@]}"; then
                return 0
            fi
            warn "国内源 ${base} 安装失败，尝试下一个源..."
            ${SUDO} rm -f /etc/apt/sources.list.d/docker.list /etc/apt/keyrings/docker.gpg
        done
    elif command -v dnf >/dev/null 2>&1 || command -v yum >/dev/null 2>&1; then
        pm="$(command -v dnf >/dev/null 2>&1 && echo dnf || echo yum)"
        distro="$([[ "${os_id}" == "fedora" ]] && echo fedora || echo centos)"
        for mirror in "https://mirrors.aliyun.com/docker-ce/linux" "https://mirrors.tuna.tsinghua.edu.cn/docker-ce/linux"; do
            base="${mirror}/${distro}"
            log "使用国内源安装 Docker CE (${base})..."
            if curl -fsSL --connect-timeout 15 --max-time 60 "${base}/docker-ce.repo" \
                | sed "s|https://download.docker.com/linux/${distro}|${base}|g" \
                | ${SUDO} tee /etc/yum.repos.d/docker-ce.repo >/dev/null \
                && ${SUDO} "${pm}" install -y "${pkgs[@]}"; then
                return 0
            fi
            warn "国内源 ${base} 安装失败，尝试下一个源..."
            ${SUDO} rm -f /etc/yum.repos.d/docker-ce.repo
            ${SUDO} "${pm}" clean metadata >/dev/null 2>&1 || true
        done
    fi
    return 1
}

ensure_docker() {
    local docker_just_installed="false"

    if ! command -v curl >/dev/null 2>&1; then
        warn "未检测到 curl，尝试自动安装..."
        pkg_install curl || warn "未能自动安装 curl，后续将自动回退容器内探活。"
    fi

    if ! command -v docker >/dev/null 2>&1; then
        log "未检测到 Docker，开始自动安装 Docker CE 与 Compose 插件..."
        command -v curl >/dev/null 2>&1 || { err "缺少 curl 无法自动安装 Docker，请手动安装后重试。"; exit 1; }
        if [[ "${USE_CN_MIRRORS}" == "true" ]]; then
            install_docker_cn || {
                warn "国内镜像直装失败，回退尝试 get.docker.com..."
                curl -fsSL --connect-timeout 15 --max-time 60 https://get.docker.com | ${SUDO} sh -s -- --mirror Aliyun
            }
        else
            curl -fsSL --connect-timeout 15 --max-time 60 https://get.docker.com | ${SUDO} sh
        fi
        docker_service_ctl enable_start
        docker_just_installed="true"
        local target_user="${SUDO_USER:-${USER:-}}"
        [[ -n "${target_user}" && "${target_user}" != "root" ]] && ${SUDO} usermod -aG docker "${target_user}" || true
        log "Docker 安装并启动完成。"
    else
        log "检测到已安装 Docker: $(docker --version)"
    fi

    if [[ ! -f /etc/docker/daemon.json ]]; then
        ${SUDO} mkdir -p /etc/docker
        local mirror_line="" raw_mirrors="${DOCKER_REGISTRY_MIRRORS:-}"
        if [[ -z "${raw_mirrors}" && "${USE_CN_MIRRORS}" == "true" ]]; then
            raw_mirrors="https://docker.m.daocloud.io,https://docker.1ms.run,https://docker.xuanyuan.me"
        fi
        if [[ -n "${raw_mirrors}" ]]; then
            local mirror_json="" item trimmed
            local -a mirror_items=()
            IFS=',' read -ra mirror_items <<< "${raw_mirrors}"
            for item in "${mirror_items[@]}"; do
                trimmed="$(printf '%s' "${item}" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
                [[ -n "${trimmed}" ]] && mirror_json="${mirror_json:+${mirror_json}, }\"${trimmed}\""
            done
            [[ -n "${mirror_json}" ]] && mirror_line="  \"registry-mirrors\": [${mirror_json}],"
        fi
        printf '{\n%s\n  "log-driver": "json-file",\n  "log-opts": {\n    "max-size": "50m",\n    "max-file": "3"\n  }\n}\n' "${mirror_line}" \
            | sed '/^$/d' | ${SUDO} tee /etc/docker/daemon.json >/dev/null
        if [[ "${docker_just_installed}" == "true" || -z "$(${SUDO} docker ps -q 2>/dev/null || true)" ]]; then
            log "已写入默认 /etc/docker/daemon.json（USE_CN_MIRRORS=${USE_CN_MIRRORS}），重启 Docker 生效..."
            docker_service_ctl restart
        else
            warn "已写入 /etc/docker/daemon.json，检测到宿主机有其他运行中容器，已跳过自动重启 Docker，请择机手动重启生效。"
        fi
    fi

    if ! ${SUDO} docker info >/dev/null 2>&1; then
        log "Docker 服务未运行，尝试启动..."
        docker_service_ctl enable_start
    fi

    if ! ${SUDO} docker compose version >/dev/null 2>&1; then
        warn "未检测到 docker compose v2 插件，尝试补装..."
        pkg_install docker-compose-plugin || { err "无法自动安装 docker-compose-plugin，请手动安装后重试。"; exit 1; }
    fi
    log "Docker Compose 版本: $(${SUDO} docker compose version)"
}

# ==============================================================================
# Step 3: 初始化 runtime 目录、生成密码、持久化配置并增量授权
# ==============================================================================
init_runtime_and_secrets() {
    log "原地初始化运行时目录: ${RUNTIME_DIR}"
    ${SUDO} mkdir -p \
        "${RUNTIME_DIR}/jenkins_home" \
        "${RUNTIME_DIR}"/cache/{m2,npm,node,frontend-dist} \
        "${RUNTIME_DIR}"/data/{keys,postgres,ssh,ai-kb} \
        "${RUNTIME_DIR}"/logs/{baosys-manager,baosys-manager-web,baosys-ai,baosys-ai-web,nginx} \
        "${RUNTIME_DIR}/state"
    [[ "${HAS_LOCAL_SOURCE}" == "false" ]] && ${SUDO} mkdir -p "${LOCAL_SOURCE_DIR}"

    # 同步宿主机 SSH 配置并在非 manual 模式下校验远程仓库与分支权限（校验通过后再回写 cicd.env）
    sync_and_verify_git_ssh

    [[ -f "${RUNTIME_DIR}/state/release.env" ]] || write_state "${RUNTIME_DIR}/state/release.env" "APP_VERSION=latest"
    if [[ "${AUTO_ORIGIN_USED}" == "true" ]]; then
        write_state "${RUNTIME_DIR}/state/auto-origin.state" "${APP_PUBLIC_ORIGIN}"
    else
        ${SUDO} rm -f "${RUNTIME_DIR}/state/auto-origin.state"
    fi

    [[ -S /var/run/docker.sock ]] || { err "未检测到 /var/run/docker.sock，请确认 Docker 守护进程正常。"; exit 1; }
    DOCKER_GID="$(stat -c '%g' /var/run/docker.sock)"

    ensure_secret "${ENV_FILE}" "WEBHOOK_TOKEN" 32
    ensure_secret "${ENV_FILE}" "JENKINS_ADMIN_PASSWORD" 20
    ensure_secret "${ENV_FILE}" "DB_PASSWORD" 24
    ensure_secret "${ENV_FILE}" "DEFAULT_ADMIN_PASSWORD" 16 "Bao" "!"

    if [[ "${ENABLE_AI}" == "true" ]]; then
        if [[ -z "${AI_CRYPTO_MASTER_KEY:-}" ]]; then
            AI_CRYPTO_MASTER_KEY="$(openssl rand -base64 32 2>/dev/null || head -c 32 /dev/urandom | base64 | tr -d '\n')"
            set_env_value "${ENV_FILE}" "AI_CRYPTO_MASTER_KEY" "${AI_CRYPTO_MASTER_KEY}"
            log "已自动生成 AI 模型密钥加密主密钥 AI_CRYPTO_MASTER_KEY"
        fi
        ensure_secret "${ENV_FILE}" "AI_RUNTIME_INTERNAL_TOKEN" 40
        ${SUDO} cp -f \
            "${CICD_DIR}/deploy/nginx/subsystems/20-baosys-ai.conf.disabled" \
            "${CICD_DIR}/deploy/nginx/subsystems/20-baosys-ai.conf"
    else
        ${SUDO} rm -f "${CICD_DIR}/deploy/nginx/subsystems/20-baosys-ai.conf"
    fi

    # APP_VERSION 统一由 runtime/state/release.env 管理，避免 cicd.env 残留覆盖发布版本
    if ${SUDO} grep -qE "^[[:space:]]*APP_VERSION=" "${ENV_FILE}"; then
        ${SUDO} sed -i -E "/^[[:space:]]*APP_VERSION=/d" "${ENV_FILE}"
    fi
    sync_env_keys "${ENV_FILE}" \
        CICD_DIR NAMESPACE IMAGE_PREFIX DOCKER_NETWORK_NAME DOCKER_GID \
        SERVER_HOST APP_PUBLIC_ORIGIN LOCAL_SOURCE_DIR \
        DEFAULT_SOURCE_MODE GIT_REPO_URL WATCH_BRANCH TRIGGER_MODE \
        EXPOSE_POSTGRES_PORT POSTGRES_HOST_PORT DB_HOST DB_PORT

    # 仅对 Jenkins 容器 (UID 1000) 实际写入的目录增量授权
    ${SUDO} find "${RUNTIME_DIR}/jenkins_home" "${RUNTIME_DIR}/cache" "${RUNTIME_DIR}/state" \
        \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
    if [[ "${HAS_LOCAL_SOURCE}" == "true" ]]; then
        log "按需为 Jenkins (UID 1000) 授予本地源码写权限（跳过 .git、cicd 及已授权的 node_modules/target）..."
        [[ "$(stat -c '%u:%g' "${LOCAL_SOURCE_DIR}" 2>/dev/null || true)" == "1000:1000" ]] || ${SUDO} chown 1000:1000 "${LOCAL_SOURCE_DIR}"
        ${SUDO} find "${LOCAL_SOURCE_DIR}" \
            \( -path "${LOCAL_SOURCE_DIR}/.git" -o -path "${CICD_DIR}" \) -prune \
            -o \( \( -name node_modules -o -name target \) -type d -uid 1000 -gid 1000 \) -prune \
            -o \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
    fi
}

# ==============================================================================
# Step 4: 生成持久化 RSA-3072 JWT 签名密钥（已存在永久复用）
# ==============================================================================
init_signing_key() {
    local key_file="${RUNTIME_DIR}/data/keys/signing-jwks.json"
    if [[ -s "${key_file}" ]]; then
        log "检测到已有 JWT 签名密钥，复用: ${key_file}"
        return 0
    fi
    [[ -e "${key_file}" ]] && { warn "清理空的残留密钥文件: ${key_file}"; ${SUDO} rm -f "${key_file}"; }

    log "首次生成持久化 JWT 签名私钥: ${key_file}"
    ${SUDO} docker run --rm \
        -v "${RUNTIME_DIR}/data/keys:/keys" \
        -v "${CICD_DIR}/scripts:/scripts:ro" \
        "${MAVEN_JDK_IMAGE}" \
        java /scripts/GenerateSigningKey.java /keys/signing-jwks.json
    ${SUDO} chown 1000:1000 "${key_file}"
    ${SUDO} chmod 640 "${key_file}"
}

# ==============================================================================
# Step 5: 创建或校对 Docker 固定子网（冲突自动顺延，始终同步代理正则）
# ==============================================================================
init_docker_network() {
    local actual_subnet="" prefix="" octet expected_proxy

    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        actual_subnet="$(${SUDO} docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}}{{end}}' "${DOCKER_NETWORK_NAME}" 2>/dev/null || true)"
        log "Docker 网络 [${DOCKER_NETWORK_NAME}] 已存在（子网: ${actual_subnet:-未知}）。"
        [[ -n "${actual_subnet}" ]] && SUBNET_CIDR="${actual_subnet}"
    else
        if [[ "${SUBNET_CIDR}" =~ ^([0-9]+\.[0-9]+\.[0-9]+)\.0/24$ && "${NGINX_STATIC_IP}" != "${BASH_REMATCH[1]}."* ]]; then
            NGINX_STATIC_IP="${BASH_REMATCH[1]}.10"
            warn "NGINX_STATIC_IP 与子网 ${SUBNET_CIDR} 不匹配，自动同步为 ${NGINX_STATIC_IP}。"
        fi
        log "创建 Docker 隔离网络 [${DOCKER_NETWORK_NAME}] (子网: ${SUBNET_CIDR})..."
        if ! ${SUDO} docker network create --driver bridge --subnet "${SUBNET_CIDR}" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
            warn "子网 ${SUBNET_CIDR} 冲突，自动探测可用子网..."
            local created="false"
            for octet in {1..50}; do
                if ${SUDO} docker network create --driver bridge --subnet "10.228.${octet}.0/24" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
                    SUBNET_CIDR="10.228.${octet}.0/24"
                    NGINX_STATIC_IP="10.228.${octet}.10"
                    created="true"
                    log "已自动分配子网 ${SUBNET_CIDR}（Nginx 固定 IP: ${NGINX_STATIC_IP}）。"
                    break
                fi
            done
            [[ "${created}" == "true" ]] || { err "无法自动分配可用的 Docker 子网，请修改 ${ENV_FILE} 中的 SUBNET_CIDR 后重试。"; exit 1; }
        fi
    fi

    # 校对 Nginx 静态 IP 与子网匹配，并始终同步 GATEWAY_TRUSTED_PROXIES
    if [[ "${SUBNET_CIDR}" =~ ^([0-9]+\.[0-9]+\.[0-9]+)\.0/24$ ]]; then
        prefix="${BASH_REMATCH[1]}"
        if [[ "${NGINX_STATIC_IP}" != "${prefix}."* ]]; then
            warn "NGINX_STATIC_IP (${NGINX_STATIC_IP}) 与实际子网 ${SUBNET_CIDR} 不匹配，自动同步为 ${prefix}.10。"
            NGINX_STATIC_IP="${prefix}.10"
        fi
    else
        warn "当前使用非 /24 子网 (${SUBNET_CIDR})，请确认 NGINX_STATIC_IP (${NGINX_STATIC_IP}) 位于该网段内。"
    fi

    expected_proxy="$(printf '%s' "${NGINX_STATIC_IP}" | sed 's/\./\\./g')"
    GATEWAY_TRUSTED_PROXIES="${expected_proxy}"
    sync_env_keys "${ENV_FILE}" SUBNET_CIDR NGINX_STATIC_IP GATEWAY_TRUSTED_PROXIES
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
        [[ "${EXPOSE_POSTGRES_PORT}" == "true" ]] && port_tip="对外映射端口: ${POSTGRES_HOST_PORT}->5432"
        log "启动内置隔离 PostgreSQL 17 容器 (命名空间: ${NAMESPACE}-app，${port_tip})..."
        if compose_app --profile bundled-db up -d --wait baosys-postgres; then
            log "内置 PostgreSQL 已就绪（库: ${DB_NAME}，表结构由 Flyway 自动初始化）。"
            return 0
        fi
        err "内置 PostgreSQL 启动或就绪检查失败！排查命令：docker compose --env-file ${ENV_FILE} --env-file ${RUNTIME_DIR}/state/release.env -f ${CICD_DIR}/deploy/docker-compose.app.yml logs --tail 80 baosys-postgres"
        exit 1
    fi

    if [[ -n "$(compose_app --profile bundled-db ps -q --status running baosys-postgres 2>/dev/null || true)" ]]; then
        warn "已切换为外部数据库（BUNDLED_POSTGRES=false），但旧的内置 baosys-postgres 容器仍在运行，可按需手动停止。"
    fi
    if [[ -z "${DB_HOST:-}" || -z "${DB_NAME:-}" ]]; then
        err "BUNDLED_POSTGRES=false 且 SKIP_DB_INIT=false 时，必须在 ${ENV_FILE} 中配置 DB_HOST 与 DB_NAME。"; exit 1
    fi
    if [[ ! "${DB_NAME}" =~ ^[A-Za-z_][A-Za-z0-9_-]*$ ]]; then
        err "DB_NAME 包含非法字符（仅允许字母/数字/下划线/短横线）: ${DB_NAME}"; exit 1
    fi

    log "检查外部 PostgreSQL (${DB_HOST}:${DB_PORT}) 中的数据库 [${DB_NAME}]..."
    local pg_image="${POSTGRES_IMAGE}"
    if ! ${SUDO} docker image inspect "${pg_image}" >/dev/null 2>&1 \
        && ${SUDO} docker image inspect "postgres:16-alpine" >/dev/null 2>&1; then
        pg_image="postgres:16-alpine"
    fi

    local psql_cmd=(${SUDO} docker run --rm --network host -e "PGPASSWORD=${DB_PASSWORD}" -e "PGCONNECT_TIMEOUT=10" "${pg_image}" \
        psql -h "${DB_HOST}" -p "${DB_PORT}" -U "${DB_USERNAME}" -d postgres)
    local query_out="" create_out=""
    if ! query_out="$("${psql_cmd[@]}" -tAc "SELECT 1 FROM pg_database WHERE datname='${DB_NAME}';" 2>&1)"; then
        err "连接外部 PostgreSQL (${DB_HOST}:${DB_PORT}) 失败：${query_out}"; exit 1
    fi
    if [[ "${query_out}" == "1" ]]; then
        log "外部数据库 [${DB_NAME}] 已存在，直接复用。"
    elif create_out="$("${psql_cmd[@]}" -c "CREATE DATABASE \"${DB_NAME}\" ENCODING 'UTF8';" 2>&1)"; then
        log "外部数据库 [${DB_NAME}] 创建成功（表结构由 Flyway 自动初始化）。"
    else
        err "自动创建外部数据库 [${DB_NAME}] 失败：${create_out}"; exit 1
    fi
}

# ==============================================================================
# Step 7: 按需构建并启动 Jenkins 容器（无变更时不重启现有实例）
# ==============================================================================
deploy_jenkins() {
    local compose_file="${CICD_DIR}/jenkins/docker-compose.jenkins.yml"
    local build_hash_file="${RUNTIME_DIR}/state/jenkins-build.hash"
    local config_hash_file="${RUNTIME_DIR}/state/jenkins-config.hash"
    local build_hash config_hash prev_build_hash prev_config_hash running_id
    local need_build="false" need_recreate="false"

    build_hash="$({ printf 'USE_CN_MIRRORS=%s\nMAVEN_JDK_IMAGE=%s\nDOCKER_CLI_IMAGE=%s\nJENKINS_IMAGE=%s\n' \
        "${USE_CN_MIRRORS:-true}" "${MAVEN_JDK_IMAGE:-maven:3.9-eclipse-temurin-25}" \
        "${DOCKER_CLI_IMAGE:-docker:27-cli}" "${JENKINS_IMAGE:-jenkins/jenkins:lts-jdk21}"; \
        cat_files "${CICD_DIR}/jenkins/Dockerfile" "${CICD_DIR}/jenkins/plugins.txt" "${CICD_DIR}/jenkins/settings.xml"; } | calc_hash)"
    config_hash="$(cat_files "${ENV_FILE}" "${compose_file}" "${CICD_DIR}/jenkins/casc.yaml" "${CICD_DIR}/pipeline/Jenkinsfile" | calc_hash)"
    prev_build_hash="$(read_state "${build_hash_file}")"
    prev_config_hash="$(read_state "${config_hash_file}")"

    if ! ${SUDO} docker image inspect "${IMAGE_PREFIX}-jenkins:lts" >/dev/null 2>&1 || [[ "${build_hash}" != "${prev_build_hash}" ]]; then
        need_build="true"
    fi
    running_id="$(${SUDO} docker compose --env-file "${ENV_FILE}" -f "${compose_file}" ps -q --status running baosys-jenkins 2>/dev/null || true)"
    [[ "${config_hash}" != "${prev_config_hash}" ]] && need_recreate="true"

    if [[ "${need_build}" == "false" && "${need_recreate}" == "false" && -n "${running_id}" ]]; then
        log "Jenkins 镜像与配置无变化，保持当前运行中实例 (命名空间: ${NAMESPACE}-jenkins，不中断现有任务)。"
    else
        local up_args=(up -d)
        if [[ "${need_build}" == "true" ]]; then
            up_args+=(--build)
            log "Jenkins 镜像不存在或构建文件变更，构建并启动 (DOCKER_GID=${DOCKER_GID})..."
        elif [[ "${need_recreate}" == "true" && -n "${running_id}" ]]; then
            log "Jenkins 配置/流水线变更，跳过镜像重建并更新容器以重新加载 JCasC..."
        else
            log "启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins，DOCKER_GID=${DOCKER_GID})..."
        fi
        [[ "${need_recreate}" == "true" && -n "${running_id}" ]] && up_args+=(--force-recreate)
        ${SUDO} docker compose --env-file "${ENV_FILE}" -f "${compose_file}" "${up_args[@]}"
    fi

    log "等待 Jenkins 服务就绪 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local elapsed=0 code=""
    while (( elapsed < 150 )); do
        if command -v curl >/dev/null 2>&1; then
            code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${JENKINS_PORT}/login" || true)"
        else
            code="$(${SUDO} docker compose --env-file "${ENV_FILE}" -f "${compose_file}" \
                exec -T baosys-jenkins curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:8080/login" 2>/dev/null || true)"
        fi
        if [[ "${code}" == "200" ]]; then
            write_state "${build_hash_file}" "${build_hash}"
            write_state "${config_hash_file}" "${config_hash}"
            log "Jenkins 已就绪！（耗时 ${elapsed}s）"
            return 0
        fi
        sleep 3
        elapsed=$((elapsed + 3))
    done

    err "Jenkins 在 150s 内未就绪，请检查日志：docker compose --env-file ${ENV_FILE} -f ${compose_file} logs --tail 100"
    exit 1
}

# ==============================================================================
# 输出部署摘要与手动触发指引
# ==============================================================================
print_summary() {
    local git_repo_display="（未配置）"
    if [[ -n "${GIT_REPO_URL:-}" ]]; then
        git_repo_display="${GIT_REPO_URL} (${WATCH_BRANCH:-未指定})"
    fi
    local trigger_display="${TRIGGER_MODE}"
    if [[ "${TRIGGER_MODE}" == "both" || "${TRIGGER_MODE}" == "poll" ]]; then
        trigger_display="${TRIGGER_MODE}（轮询: ${POLL_SCM_CRON}）"
    fi
    local pg_expose_display="未对外暴露"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        pg_expose_display="已对外映射 ${SERVER_HOST}:${POSTGRES_HOST_PORT} -> 5432"
    elif [[ "${BUNDLED_POSTGRES}" != "true" ]]; then
        pg_expose_display="外部数据库"
    fi

    cat <<EOF

================================================================================
  BaoSys 单机 CI/CD 与 Jenkins 环境准备完成！
================================================================================
  1. 实例隔离信息 :
     CI/CD 目录       : ${CICD_DIR}（运行时数据: ${RUNTIME_DIR}）
     Docker 命名空间  : ${NAMESPACE}-jenkins / ${NAMESPACE}-app
     Docker 网络      : ${DOCKER_NETWORK_NAME} (${SUBNET_CIDR}, Nginx IP: ${NGINX_STATIC_IP})
     本地镜像前缀     : ${IMAGE_PREFIX}-*

  2. Jenkins 访问与下一步操作（手动触发首版构建）:
     Jenkins 地址     : http://${SERVER_HOST}:${JENKINS_PORT}
     管理员账号       : ${JENKINS_ADMIN_USER} / ${JENKINS_ADMIN_PASSWORD}
     本地源码目录     : ${LOCAL_SOURCE_DIR}（可用: ${HAS_LOCAL_SOURCE}，挂载原地构建）
     首次发版步骤     : 登录 Jenkins -> 进入 [baosys-deploy] -> 点击 [Build with Parameters]
                        保持默认 SOURCE_MODE=${DEFAULT_SOURCE_MODE}，点击 [Build] 完成首次编译与上线。
     更新环境配置     : 修改 ${ENV_FILE} 后重新执行 sudo bash ${CICD_DIR}/install-cicd.sh

  3. 远程仓库与自动监控 :
     仓库地址 / 分支  : ${git_repo_display}
     SSH 密钥同步     : ${HOST_SSH_DIR:-未检测到（仅影响 git 模式）} -> ${RUNTIME_DIR}/data/ssh
     触发模式         : ${trigger_display}
EOF
    if [[ -n "${GIT_REPO_URL:-}" && ( "${TRIGGER_MODE}" == "both" || "${TRIGGER_MODE}" == "webhook" ) ]]; then
        cat <<EOF
     Webhook URL      : http://${SERVER_HOST}:${JENKINS_PORT}/generic-webhook-trigger/invoke?token=${WEBHOOK_TOKEN}
EOF
    fi
    cat <<EOF

  4. 应用上线后访问入口与数据库 :
     Manager 管理端   : ${APP_PUBLIC_ORIGIN}/baosys-manager/
     AI 智能中台      : $([[ "${ENABLE_AI}" == "true" ]] && echo "${APP_PUBLIC_ORIGIN}/baosys-ai/" || echo "未启用（ENABLE_AI=false）")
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
    print_summary
}

main "$@"
