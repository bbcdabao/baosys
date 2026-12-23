#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD + 运行环境一键部署脚本（原地执行，三层模块化架构）
# 职责：
#   1. 基础层：读取 config-info.env、检装 Docker 与 Compose、创建隔离网络、启动 Jenkins；
#   2. 入口层：自动初始化并加载 gateway/config-info.env（统一 Nginx 骨架及入口端口检测）；
#   3. 中间件层：扫描 middleware/*/（按 config-info.env 的 ORDER、STATE=on|off、
#      EXPOSE_PORT=false|true 自管端口检测与初始化）并拉起 ${NAMESPACE}-mw；
#   4. 应用层：扫描 app/*/（按 config-info.env 的 ORDER 与 STATE=on|off）自管端口检测、
#      初始化目录与密钥、汇总 Nginx 路由；首个应用版本由用户在 Jenkins 页面手动触发。
# 用法：复制并编辑同目录 config-info.env，无参执行 sudo bash cicd/install-cicd.sh
# ==============================================================================
set -Eeuo pipefail

CICD_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
DEFAULT_REPO_ROOT="$(cd -- "${CICD_DIR}/.." && pwd -P)"
RUNTIME_DIR="${CICD_DIR}/runtime"
ENV_FILE="${CICD_DIR}/config-info.env"

HOST_HOME="" HOST_GIT_CRED_NOTE=""
AUTO_ORIGIN_USED="false"
DETECTED_GIT_URL="" DETECTED_GIT_BRANCH=""

declare -A REGISTERED_PORTS=()
SCANNED_ENABLED=()
SCANNED_DISABLED=()
LOADED_MIDDLEWARES=()
DISABLED_MIDDLEWARES=()
ENABLED_APP_SUMMARY=()
DISABLED_APP_SUMMARY=()
APP_ENTRY_ROUTES=()
MODULE_SUMMARY_NOTES=()
MANAGED_ENV_FILES=()

log()  { echo -e "\033[1;32m[BAOSYS-CICD]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[1;31m[ERROR]\033[0m $*" >&2; }

if [[ $# -gt 0 ]]; then
    case "$1" in
        -h|--help)
            cat <<'EOF'
BaoSys 单机 CI/CD + 运行环境一键部署脚本（原地执行，三层模块化架构）

用法：
  1. 复制并修改全局配置：cp cicd/config-info.env.example cicd/config-info.env && vi cicd/config-info.env
  2. 原地安装/更新（无参执行）：sudo bash cicd/install-cicd.sh
     （首次运行会自动从各子模块的 config-info.env.example 复制生成 config-info.env，已存在绝不覆盖）
  3. 如需调整中间件或业务子系统启停/端口，修改对应模块的 config-info.env（ORDER / STATE / EXPOSE_PORT）后重跑本脚本
  4. 完成后登录 Jenkins，在 baosys-deploy 中手动点击 Build 触发首个版本部署。
EOF
            exit 0
            ;;
        *)
            err "本脚本不使用命令行配置参数（收到: $*）。请直接编辑 ${ENV_FILE} 后无参执行：sudo bash $0"
            exit 1
            ;;
    esac
fi

SUDO=""
if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    command -v sudo >/dev/null 2>&1 || { err "当前非 root 用户且未安装 sudo，请使用 root 运行本脚本。"; exit 1; }
    SUDO="sudo"
fi

# ------------------------------------------------------------------------------
# 通用工具函数
# ------------------------------------------------------------------------------
cat_files() { ${SUDO} cat "$@"; }

read_file_text() {
    if [[ -r "$1" ]]; then cat "$1"; else ${SUDO} cat "$1"; fi
}

calc_hash() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum | awk '{print $1}'
    else
        cksum | awk '{print $1 "-" $2}'
    fi
}

read_state()  { [[ -f "$1" ]] && cat_files "$1" 2>/dev/null | tr -d '\r\n' || true; }
write_state() { printf '%s\n' "$2" | ${SUDO} tee "$1" >/dev/null; ${SUDO} chown 1000:1000 "$1"; }
trim_str()    { printf '%s' "$1" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'; }

normalize_dir() {
    local p="${1%/}"
    printf '%s' "${p:-/}"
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

# 将单行逗号分隔字符串拆分为逐行输出（保留每项内部空格，过滤空项）
split_csv_lines() {
    local raw="${1:-}"
    [[ -n "${raw}" ]] || return 0
    local items=() item
    IFS=',' read -r -a items <<< "${raw}"
    for item in "${items[@]}"; do
        item="$(trim_str "${item}")"
        [[ -n "${item}" ]] && printf '%s\n' "${item}"
    done
}

read_env_value() {
    local file="$1" key="$2" val=""
    [[ -f "${file}" ]] || return 0
    val="$(read_file_text "${file}" | grep -E "^[[:space:]]*${key}=" 2>/dev/null | tail -n 1 | cut -d'=' -f2- | tr -d '\r' || true)"
    val="$(trim_str "${val}")"
    if [[ "${val}" =~ ^\"(.*)\"$ || "${val}" =~ ^\'(.*)\'$ ]]; then
        val="${BASH_REMATCH[1]}"
    fi
    trim_str "${val}"
}

load_env_file() {
    local file="$1" line key val
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line%$'\r'}"
        [[ "${line}" =~ ^[[:space:]]*(#|$) ]] && continue
        if [[ "${line}" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            key="${BASH_REMATCH[2]}"
            val="$(trim_str "${BASH_REMATCH[3]}")"
            [[ "${val}" =~ ^\"(.*)\"$ || "${val}" =~ ^\'(.*)\'$ ]] && val="${BASH_REMATCH[1]}"
            export "${key}=${val}"
        fi
    done < <(read_file_text "${file}")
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
    for key in "$@"; do
        set_env_value "${file}" "${key}" "${!key:-}"
    done
}

# 在干净子 shell 中执行 docker compose（清理已导入的 config-info.env 变量与 APP_VERSION，确保 100% 遵循 --env-file）
run_compose_clean() {
    (
        local ef key
        for ef in "${MANAGED_ENV_FILES[@]}"; do
            [[ -f "${ef}" ]] || continue
            while IFS= read -r key; do
                [[ -n "${key}" ]] && unset "${key}" 2>/dev/null || true
            done < <(read_file_text "${ef}" | awk -F= '/^[[:space:]]*(export[[:space:]]+)?[A-Za-z_][A-Za-z0-9_]*=/{k=$1; sub(/^[[:space:]]*(export[[:space:]]+)?/, "", k); sub(/[[:space:]]+$/, "", k); print k}')
        done
        unset APP_VERSION 2>/dev/null || true
        ${SUDO} docker compose "$@"
    )
}

# 检查已有 config-info.env 是否缺少同目录 config-info.env.example 中新增的键，仅提示不覆写
warn_missing_example_keys() {
    local env_file="$1" example_file="$2" label="$3"
    [[ -f "${env_file}" && -f "${example_file}" ]] || return 0
    local missing=() key
    while IFS= read -r key; do
        [[ -n "${key}" ]] || continue
        if ! ${SUDO} grep -qE "^[[:space:]]*(export[[:space:]]+)?${key}=" "${env_file}"; then
            missing+=("${key}")
        fi
    done < <(awk -F= '
        /^[[:space:]]*(#|$)/ { next }
        /^[[:space:]]*(export[[:space:]]+)?[A-Za-z_][A-Za-z0-9_]*=/ {
            k=$1; sub(/^[[:space:]]*(export[[:space:]]+)?/, "", k); sub(/[[:space:]]+$/, "", k)
            if (!seen[k]++) print k
        }
    ' "${example_file}" 2>/dev/null)
    if [[ ${#missing[@]} -gt 0 ]]; then
        warn "[${label}] ${env_file} 缺少模板中新增的配置项: ${missing[*]}（可对照 ${example_file} 按需补充）。"
    fi
}

# 确保子模块目录存在 config-info.env：首次缺失时自动从 config-info.env.example 复制（已存在绝不覆盖）
ensure_module_env_file() {
    local mod_dir="$1" label="$2"
    local env_file="${mod_dir}/config-info.env"
    local example_file="${mod_dir}/config-info.env.example"
    if [[ ! -f "${env_file}" ]]; then
        if [[ -f "${example_file}" ]]; then
            ${SUDO} cp "${example_file}" "${env_file}"
            log "[${label}] 首次初始化配置，已自动复制模板 -> ${env_file}"
        else
            return 1
        fi
    else
        warn_missing_example_keys "${env_file}" "${example_file}" "${label}"
    fi
    MANAGED_ENV_FILES+=("${env_file}")
    return 0
}

# 通用模块目录扫描器：按 ORDER 升序分离 STATE=on 与 STATE=off（供 middleware 与 app 共用）
scan_module_dirs() {
    local root_dir="$1" kind="$2" default_order="$3" default_state="$4" skip_name="${5:-}"
    SCANNED_ENABLED=()
    SCANNED_DISABLED=()
    [[ -d "${root_dir}" ]] || return 0

    local raw_enabled=() dir name env_file order state
    for dir in "${root_dir}"/*/; do
        [[ -d "${dir}" ]] || continue
        dir="${dir%/}"
        name="$(basename "${dir}")"
        [[ -n "${skip_name}" && "${name}" == "${skip_name}" ]] && continue

        if ! ensure_module_env_file "${dir}" "${kind}/${name}"; then
            warn "跳过 ${kind}/${name}（缺少 config-info.env 与 config-info.env.example）。"
            continue
        fi
        env_file="${dir}/config-info.env"

        order="$(read_env_value "${env_file}" "ORDER")"
        [[ -n "${order}" ]] || order="${default_order}"
        if [[ ! "${order}" =~ ^[0-9]+$ ]]; then
            err "${kind}/${name} 的 ${env_file} 中 ORDER 必须为非负整数，当前值: ${order:-空}"
            exit 1
        fi

        state="$(read_env_value "${env_file}" "STATE" | tr '[:upper:]' '[:lower:]')"
        [[ -n "${state}" ]] || state="${default_state}"
        if [[ "${state}" != "on" && "${state}" != "off" ]]; then
            err "${kind}/${name} 的 ${env_file} 中 STATE 仅支持 on 或 off，当前值: ${state:-空}"
            exit 1
        fi

        if [[ "${state}" == "off" ]]; then
            SCANNED_DISABLED+=("${name} (ORDER=${order}, STATE=off)")
            continue
        fi
        raw_enabled+=("$(printf '%06d|%s|%s' "${order}" "${name}" "${dir}")")
    done

    if [[ ${#raw_enabled[@]} -gt 0 ]]; then
        mapfile -t SCANNED_ENABLED < <(printf '%s\n' "${raw_enabled[@]}" | LC_ALL=C sort)
    fi
}

generate_secret() {
    local len="${1:-24}"
    (
        set +o pipefail
        if command -v openssl >/dev/null 2>&1; then
            openssl rand -base64 64 | tr -dc 'A-Za-z0-9' | head -c "${len}"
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
        export "${key}"
        set_env_value "${file}" "${key}" "${cur}"
        log "已自动生成随机 ${key} 并写入 ${file}"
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

resolve_host_home() {
    local configured="${HOST_HOME:-}" sudo_home=""
    if [[ -n "${configured}" ]]; then
        HOST_HOME="$(normalize_dir "${configured}")"
        return 0
    fi
    if [[ -n "${SUDO_USER:-}" && "${SUDO_USER}" != "root" ]]; then
        sudo_home="$(getent passwd "${SUDO_USER}" 2>/dev/null | cut -d: -f6 || true)"
        if [[ -n "${sudo_home}" && -d "${sudo_home}" ]]; then
            HOST_HOME="$(normalize_dir "${sudo_home}")"
            return 0
        fi
    fi
    HOST_HOME="$(normalize_dir "${HOME:-/root}")"
}

prepare_host_git_dirs() {
    resolve_host_home
    if ! ${SUDO} test -d "${HOST_HOME}"; then
        err "宿主机目录 HOST_HOME=${HOST_HOME} 不存在，请在 ${ENV_FILE} 中检查 HOST_HOME 配置。"
        exit 1
    fi

    local owner ssh_dir config_dir git_dir legacy_cred target_cred
    owner="$(${SUDO} stat -c '%u:%g' "${HOST_HOME}")"
    ssh_dir="${HOST_HOME}/.ssh"
    config_dir="${HOST_HOME}/.config"
    git_dir="${config_dir}/git"
    legacy_cred="${HOST_HOME}/.git-credentials"
    target_cred="${git_dir}/credentials"

    # 确保待挂载目录存在且属主归宿主机用户（防止 Docker 自动以 root 创建导致后续无法写入）
    if ! ${SUDO} test -d "${ssh_dir}"; then
        ${SUDO} mkdir -p "${ssh_dir}"
        ${SUDO} chown "${owner}" "${ssh_dir}"
        ${SUDO} chmod 700 "${ssh_dir}"
    fi
    if ! ${SUDO} test -d "${config_dir}"; then
        ${SUDO} mkdir -p "${config_dir}"
        ${SUDO} chown "${owner}" "${config_dir}"
    fi
    if ! ${SUDO} test -d "${git_dir}"; then
        ${SUDO} mkdir -p "${git_dir}"
        ${SUDO} chown "${owner}" "${git_dir}"
        ${SUDO} chmod 700 "${git_dir}"
    fi

    if ${SUDO} test -f "${target_cred}"; then
        HOST_GIT_CRED_NOTE="已就绪 (${target_cred}，热生效)"
    elif ${SUDO} test -f "${legacy_cred}"; then
        ${SUDO} cp -f "${legacy_cred}" "${target_cred}"
        ${SUDO} chown "${owner}" "${target_cred}"
        ${SUDO} chmod 600 "${target_cred}"
        HOST_GIT_CRED_NOTE="已从 ${legacy_cred} 复制至 ${target_cred}（建议执行 mv ${legacy_cred} ${target_cred} 以保证后续改密自动同步）"
        log "已将宿主机已有凭证 ${legacy_cred} 同步至 ${target_cred}。"
    else
        ${SUDO} touch "${target_cred}"
        ${SUDO} chown "${owner}" "${target_cred}"
        ${SUDO} chmod 600 "${target_cred}"
        HOST_GIT_CRED_NOTE="已初始化空凭证文件 (${target_cred}，宿主机 git pull 缓存后实时生效)"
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
        if [[ "${action}" == "restart" ]]; then ${SUDO} systemctl restart docker; else ${SUDO} systemctl enable --now docker; fi
    elif command -v service >/dev/null 2>&1; then
        if [[ "${action}" == "restart" ]]; then ${SUDO} service docker restart; else ${SUDO} service docker start; fi
    else
        warn "未检测到 systemctl 或 service 命令，请手动确认 Docker 守护进程已启动。"
    fi
}

# ------------------------------------------------------------------------------
# 通用端口校验与跨模块冲突检测工具（供基础层、gateway、middleware 与 app 各自调用）
# ------------------------------------------------------------------------------
validate_port() {
    if [[ ! "$1" =~ ^[0-9]+$ ]] || (( $1 < 1 || $1 > 65535 )); then
        err "$2 必须是 1~65535 之间的整数端口，当前值: $1"
        exit 1
    fi
}

is_port_listening() {
    local port="$1"
    if command -v ss >/dev/null 2>&1; then
        ss -tln 2>/dev/null | awk 'NR>1 {print $4}' | grep -qE "(^|:)${port}$"
    elif command -v netstat >/dev/null 2>&1; then
        netstat -tln 2>/dev/null | awk '{print $4}' | grep -qE "(^|:)${port}$"
    elif command -v lsof >/dev/null 2>&1; then
        lsof -nP -iTCP:"${port}" -sTCP:LISTEN >/dev/null 2>&1
    elif (exec 3<>"/dev/tcp/127.0.0.1/${port}") 2>/dev/null; then
        return 0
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
        warn "端口 ${port} (${label}) 正由当前实例 [${project}] 占用，更新时将自动复用/重建。"
        return 0
    fi
    err "端口 ${port} (${label}) 已被其他进程占用，安装已中止！请先释放端口或在对应 config-info.env 中修改 ${label}。"
    exit 1
}

register_and_check_port() {
    local port="$1" label="$2" project="$3"
    validate_port "${port}" "${label}"
    if [[ -n "${REGISTERED_PORTS[${port}]:-}" ]]; then
        err "端口 ${port} (${label}) 与 ${REGISTERED_PORTS[${port}]} 冲突，请在对应 config-info.env 中错开端口！"
        exit 1
    fi
    check_port_available "${port}" "${label}" "${project}"
    REGISTERED_PORTS["${port}"]="${label}"
}

# 解析模块声明的逗号分隔 HOST_PORTS（格式：<环境变量名>:<默认端口> 或纯端口号），逐一校验并登记
register_declared_host_ports() {
    local specs="$1" project="$2" spec var_name default_port val
    while IFS= read -r spec; do
        [[ -n "${spec}" ]] || continue
        if [[ "${spec}" == *:* ]]; then
            var_name="${spec%%:*}"
            default_port="${spec#*:}"
            val="${!var_name:-${default_port}}"
            printf -v "${var_name}" '%s' "${val}"
            export "${var_name}"
            register_and_check_port "${val}" "${var_name}" "${project}"
        else
            register_and_check_port "${spec}" "${spec}" "${project}"
        fi
    done < <(split_csv_lines "${specs}")
}

# ------------------------------------------------------------------------------
# Step 1: 一次性加载 config-info.env、清理 CRLF、初始化 gateway 并校验基础/入口端口
# ------------------------------------------------------------------------------
load_and_check_config() {
    if [[ ! -f "${ENV_FILE}" ]]; then
        err "未找到全局配置文件: ${ENV_FILE}。请先复制模板并按需修改：cp ${CICD_DIR}/config-info.env.example ${ENV_FILE}"
        exit 1
    fi

    # 仅转换确实含 Windows CRLF 的配置文件，避免破坏缓存 mtime
    local crlf_files=() f
    while IFS= read -r -d '' f; do crlf_files+=("${f}"); done < <(
        LC_ALL=C grep -IlZr $'\r' \
            "${CICD_DIR}/jenkins" "${CICD_DIR}/gateway" "${CICD_DIR}/middleware" "${CICD_DIR}/app" "${CICD_DIR}/pipeline" \
            "${CICD_DIR}/config-info.env.example" "${ENV_FILE}" \
            2>/dev/null || true
    )
    if [[ ${#crlf_files[@]} -gt 0 ]]; then
        log "检测到 ${#crlf_files[@]} 个含 CRLF 行尾的配置文件，自动转换为 LF..."
        ${SUDO} sed -i 's/\r$//' "${crlf_files[@]}"
    fi

    warn_missing_example_keys "${ENV_FILE}" "${CICD_DIR}/config-info.env.example" "全局配置"
    MANAGED_ENV_FILES+=("${ENV_FILE}")

    local script_cicd_dir="${CICD_DIR}"
    load_env_file "${ENV_FILE}"
    CICD_DIR="${script_cicd_dir}"

    # 1. 命名空间与全局默认值
    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-$(derive_default_namespace)}")"
    if [[ -z "${NAMESPACE}" ]]; then
        err "无法从当前目录 [${CICD_DIR}] 推导合法的 Docker 命名空间，请在 ${ENV_FILE} 中手动指定 NAMESPACE（英文/数字）。"
        exit 1
    fi
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"
    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
    JENKINS_PORT="${JENKINS_PORT:-20000}"
    POLL_SCM_CRON="${POLL_SCM_CRON:-H/30 * * * *}"
    SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}"
    JENKINS_ADMIN_USER="${JENKINS_ADMIN_USER:-admin}"

    log "CI/CD 运行目录: ${CICD_DIR} | Docker 命名空间: ${NAMESPACE}"

    # 2. 校验基础层（Jenkins）与统一入口层（gateway/config-info.env）宿主机端口
    register_and_check_port "${JENKINS_PORT}" "JENKINS_PORT" "${NAMESPACE}-jenkins"
    if ensure_module_env_file "${CICD_DIR}/gateway" "gateway"; then
        HOST_PORTS=""
        RUNTIME_DIRS=""
        load_env_file "${CICD_DIR}/gateway/config-info.env"
        register_declared_host_ports "${HOST_PORTS}" "${NAMESPACE}-app"
    fi
    APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
    log "基础层与入口层端口检测通过：JENKINS_PORT=${JENKINS_PORT}, APP_HTTP_PORT=${APP_HTTP_PORT}"

    # 3. 校验 Git 仓库、分支与触发模式（支持 SSH / HTTP / HTTPS，不做协议限制）
    GIT_REPO_URL="$(trim_str "${GIT_REPO_URL:-}")"
    WATCH_BRANCH="$(trim_str "${WATCH_BRANCH:-}")"
    TRIGGER_MODE="$(trim_str "${TRIGGER_MODE:-}")"

    if [[ "${GIT_REPO_URL}" == *"your-org"* || "${GIT_REPO_URL}" == *"CHANGE_ME"* ]]; then
        GIT_REPO_URL=""
    fi
    if [[ -n "${GIT_REPO_URL}" && -z "${WATCH_BRANCH}" ]] || [[ -z "${GIT_REPO_URL}" && -n "${WATCH_BRANCH}" ]]; then
        err "GIT_REPO_URL 与 WATCH_BRANCH 必须同时配置，或同时留空以启用自动检测。"
        exit 1
    elif [[ -z "${GIT_REPO_URL}" && -z "${WATCH_BRANCH}" ]]; then
        if detect_local_git_info "${DEFAULT_REPO_ROOT}"; then
            GIT_REPO_URL="${DETECTED_GIT_URL}"
            WATCH_BRANCH="${DETECTED_GIT_BRANCH}"
            log "已自动检测到当前工程 Git 仓库与分支: ${GIT_REPO_URL} (${WATCH_BRANCH})"
        else
            warn "未配置 GIT_REPO_URL 与 WATCH_BRANCH，且未能从上级目录 .git 自动获取。"
        fi
    fi

    if [[ -z "${TRIGGER_MODE}" ]]; then
        TRIGGER_MODE="manual"
        log "TRIGGER_MODE 未配置，自动设为 manual。"
    fi
    if [[ ! "${TRIGGER_MODE}" =~ ^(both|webhook|poll|manual)$ ]]; then
        err "TRIGGER_MODE 仅支持 both / webhook / poll / manual，当前值: ${TRIGGER_MODE}"
        exit 1
    fi
    if [[ "${TRIGGER_MODE}" != "manual" && ( -z "${GIT_REPO_URL}" || -z "${WATCH_BRANCH}" ) ]]; then
        err "TRIGGER_MODE=${TRIGGER_MODE} 要求 GIT_REPO_URL 与 WATCH_BRANCH 均已配置（或将 TRIGGER_MODE 设为 manual）。"
        exit 1
    fi

    # 4. 探测本机地址并维护对外公开 Origin（仅留空或与上次自动值一致时更新，绝不覆盖用户手动配置）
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
    local prev_auto_origin
    prev_auto_origin="$(read_state "${RUNTIME_DIR}/state/auto-origin.state")"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN:-}"
    APP_PUBLIC_ORIGIN="${APP_PUBLIC_ORIGIN%/}"
    if [[ -z "${APP_PUBLIC_ORIGIN}" \
        || ( -n "${prev_auto_origin}" && "${APP_PUBLIC_ORIGIN}" == "${prev_auto_origin}" ) ]]; then
        APP_PUBLIC_ORIGIN="${default_origin}"
        AUTO_ORIGIN_USED="true"
    fi

    # 5. 生成基础层公共密钥并统一写回核心配置（清除残留 APP_VERSION 避免覆盖 release.env）
    ensure_secret "${ENV_FILE}" "WEBHOOK_TOKEN" 32
    ensure_secret "${ENV_FILE}" "JENKINS_ADMIN_PASSWORD" 20
    if ${SUDO} grep -qE "^[[:space:]]*APP_VERSION=" "${ENV_FILE}"; then
        ${SUDO} sed -i -E "/^[[:space:]]*APP_VERSION=/d" "${ENV_FILE}"
    fi
    sync_env_keys "${ENV_FILE}" \
        CICD_DIR NAMESPACE IMAGE_PREFIX DOCKER_NETWORK_NAME \
        SERVER_HOST APP_PUBLIC_ORIGIN GIT_REPO_URL WATCH_BRANCH TRIGGER_MODE
}

# ------------------------------------------------------------------------------
# Step 2: 检测并自动安装 Docker & Docker Compose v2
# ------------------------------------------------------------------------------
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

    if ! command -v docker >/dev/null 2>&1 || ! docker --version 2>/dev/null | grep -qi '^Docker version'; then
        log "未检测到 Docker，开始自动安装 Docker CE 与 Docker Compose 插件..."
        command -v curl >/dev/null 2>&1 || { err "未检测到 curl 且无法自动安装，请手动安装后重试。"; exit 1; }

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
        if [[ "${docker_just_installed}" == "true" || -z "$(${SUDO} docker ps -q 2>/dev/null || true)" ]]; then
            log "已写入默认 Docker 配置 /etc/docker/daemon.json（USE_CN_MIRRORS=${USE_CN_MIRRORS}），重启 Docker 使配置生效..."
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
        warn "未检测到 docker compose v2 插件，尝试自动补装..."
        pkg_install docker-compose-plugin || { err "无法自动安装 docker-compose-plugin，请手动安装后重试。"; exit 1; }
    fi
    log "Docker Compose 版本: $(${SUDO} docker compose version)"
}

# ------------------------------------------------------------------------------
# Step 3: 初始化运行时目录、宿主机 Git 热挂载、DOCKER_GID 与隔离网络
# ------------------------------------------------------------------------------
init_runtime_and_network() {
    log "原地初始化运行时目录: ${RUNTIME_DIR}"
    ${SUDO} mkdir -p \
        "${RUNTIME_DIR}/jenkins_home" \
        "${RUNTIME_DIR}"/cache/{m2,npm} \
        "${RUNTIME_DIR}/data" \
        "${RUNTIME_DIR}/logs" \
        "${RUNTIME_DIR}/state"

    if [[ -f "${CICD_DIR}/gateway/config-info.env" ]]; then
        local gw_dirs rel_dir
        gw_dirs="$(read_env_value "${CICD_DIR}/gateway/config-info.env" "RUNTIME_DIRS")"
        while IFS= read -r rel_dir; do
            [[ -n "${rel_dir}" ]] && ${SUDO} mkdir -p "${RUNTIME_DIR}/${rel_dir}"
        done < <(split_csv_lines "${gw_dirs}")
    fi

    [[ -f "${RUNTIME_DIR}/state/release.env" ]] || write_state "${RUNTIME_DIR}/state/release.env" "APP_VERSION=latest"
    if [[ "${AUTO_ORIGIN_USED}" == "true" ]]; then
        write_state "${RUNTIME_DIR}/state/auto-origin.state" "${APP_PUBLIC_ORIGIN}"
    else
        ${SUDO} rm -f "${RUNTIME_DIR}/state/auto-origin.state"
    fi

    prepare_host_git_dirs
    [[ -S /var/run/docker.sock ]] || { err "未检测到 /var/run/docker.sock，请确认 Docker 守护进程正常。"; exit 1; }
    DOCKER_GID="$(stat -c '%g' /var/run/docker.sock)"

    local actual_subnet="" prefix="" octet expected_proxy
    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        actual_subnet="$(${SUDO} docker network inspect -f '{{range .IPAM.Config}}{{println .Subnet}}{{end}}' "${DOCKER_NETWORK_NAME}" 2>/dev/null | grep -E '^[0-9]+\.' | head -n 1 || true)"
        log "Docker 网络 [${DOCKER_NETWORK_NAME}] 已存在（子网: ${actual_subnet:-未知}）。"
        [[ -n "${actual_subnet}" ]] && SUBNET_CIDR="${actual_subnet}"
    else
        log "创建 Docker 隔离网络 [${DOCKER_NETWORK_NAME}] (子网: ${SUBNET_CIDR})..."
        if ! ${SUDO} docker network create --driver bridge --subnet "${SUBNET_CIDR}" "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
            warn "子网 ${SUBNET_CIDR} 与宿主机现有网络冲突，自动探测可用子网..."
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
            if [[ "${created}" != "true" ]]; then
                err "无法自动分配可用的 Docker 子网，请手动修改 ${ENV_FILE} 中的 SUBNET_CIDR 后重试。"
                exit 1
            fi
        fi
    fi

    if [[ "${SUBNET_CIDR}" =~ ^([0-9]+\.[0-9]+\.[0-9]+)\.0/24$ ]]; then
        prefix="${BASH_REMATCH[1]}"
        if [[ "${NGINX_STATIC_IP}" != "${prefix}."* ]]; then
            warn "NGINX_STATIC_IP (${NGINX_STATIC_IP}) 与实际子网 ${SUBNET_CIDR} 不匹配，自动同步为 ${prefix}.10。"
            NGINX_STATIC_IP="${prefix}.10"
        fi
    fi

    expected_proxy="$(printf '%s' "${NGINX_STATIC_IP}" | sed 's/\./\\./g')"
    GATEWAY_TRUSTED_PROXIES="${expected_proxy}"
    sync_env_keys "${ENV_FILE}" HOST_HOME DOCKER_GID SUBNET_CIDR NGINX_STATIC_IP GATEWAY_TRUSTED_PROXIES
}

# ------------------------------------------------------------------------------
# Step 4: 自动扫描并启动中间件层（cicd/middleware/*/ -> ${NAMESPACE}-mw）
# ------------------------------------------------------------------------------
init_middlewares() {
    if [[ ! -d "${CICD_DIR}/middleware" ]]; then
        log "未检测到 middleware/ 目录，跳过中间件初始化。"
        return 0
    fi

    scan_module_dirs "${CICD_DIR}/middleware" "middleware" "50" "on"
    DISABLED_MIDDLEWARES=("${SCANNED_DISABLED[@]}")

    local mw_env_args=() mw_compose_args=() entry padded_order raw_order rel_dir
    for entry in "${SCANNED_ENABLED[@]}"; do
        IFS='|' read -r padded_order MW_NAME MW_DIR <<< "${entry}"
        raw_order="$((10#${padded_order}))"
        MW_ENV_FILE="${MW_DIR}/config-info.env"

        ORDER="" STATE="" EXPOSE_PORT="" RUNTIME_DIRS="" HOST_PORTS=""
        load_env_file "${MW_ENV_FILE}"

        EXPOSE_PORT="$(printf '%s' "${EXPOSE_PORT:-false}" | tr '[:upper:]' '[:lower:]')"
        if [[ "${EXPOSE_PORT}" != "true" && "${EXPOSE_PORT}" != "false" ]]; then
            err "中间件 [${MW_NAME}] 的 ${MW_ENV_FILE} 中 EXPOSE_PORT 仅支持 true 或 false，当前值: ${EXPOSE_PORT}"
            exit 1
        fi
        export EXPOSE_PORT

        if [[ "${EXPOSE_PORT}" == "true" ]]; then
            register_declared_host_ports "${HOST_PORTS}" "${NAMESPACE}-mw"
        fi

        while IFS= read -r rel_dir; do
            [[ -n "${rel_dir}" ]] && ${SUDO} mkdir -p "${RUNTIME_DIR}/${rel_dir}"
        done < <(split_csv_lines "${RUNTIME_DIRS}")

        if [[ -f "${MW_DIR}/init.sh" ]]; then
            log "初始化中间件 [${MW_NAME}] (ORDER=${raw_order}, EXPOSE_PORT=${EXPOSE_PORT})..."
            # shellcheck disable=SC1090
            source "${MW_DIR}/init.sh"
        else
            log "已加载中间件 [${MW_NAME}] (ORDER=${raw_order}, EXPOSE_PORT=${EXPOSE_PORT})。"
        fi

        if [[ -f "${MW_DIR}/compose.yml" ]]; then
            mw_env_args+=(--env-file "${MW_ENV_FILE}")
            mw_compose_args+=(-f "${MW_DIR}/compose.yml")
            if [[ "${EXPOSE_PORT}" == "true" && -f "${MW_DIR}/compose.port.yml" ]]; then
                mw_compose_args+=(-f "${MW_DIR}/compose.port.yml")
            fi
            if [[ "${EXPOSE_PORT}" == "true" ]]; then
                LOADED_MIDDLEWARES+=("${MW_NAME} (ORDER=${raw_order}, 端口已公开)")
            else
                LOADED_MIDDLEWARES+=("${MW_NAME} (ORDER=${raw_order}, 仅内网)")
            fi
        fi
    done

    if [[ ${#mw_compose_args[@]} -gt 0 ]]; then
        log "启动中间件集群 (命名空间: ${NAMESPACE}-mw)..."
        if ! run_compose_clean -p "${NAMESPACE}-mw" --env-file "${ENV_FILE}" "${mw_env_args[@]}" "${mw_compose_args[@]}" up -d --wait --remove-orphans; then
            err "中间件启动或健康检查失败，请排查日志：docker compose -p ${NAMESPACE}-mw --env-file ${ENV_FILE} ${mw_env_args[*]} ${mw_compose_args[*]} logs --tail 80"
            exit 1
        fi
        log "所有启用中间件容器已就绪。"
    else
        local old_mw_cids=()
        mapfile -t old_mw_cids < <(${SUDO} docker ps -aq --filter "label=com.docker.compose.project=${NAMESPACE}-mw" 2>/dev/null || true)
        if [[ ${#old_mw_cids[@]} -gt 0 ]]; then
            warn "当前所有中间件均为 STATE=off，自动停止并清理旧 [${NAMESPACE}-mw] 容器（${RUNTIME_DIR}/data/ 中的数据已保留）..."
            ${SUDO} docker rm -f "${old_mw_cids[@]}" >/dev/null
        else
            log "当前没有 STATE=on 的中间件，跳过启动 [${NAMESPACE}-mw]。"
        fi
    fi
}

# ------------------------------------------------------------------------------
# Step 5: 自动扫描应用子系统层（cicd/app/*/，按 config-info.env 的 ORDER 与 STATE=on|off）
# ------------------------------------------------------------------------------
init_apps() {
    if [[ ! -d "${CICD_DIR}/app" ]]; then
        err "未找到应用子系统目录: ${CICD_DIR}/app"
        exit 1
    fi

    scan_module_dirs "${CICD_DIR}/app" "app" "" "" "template"
    DISABLED_APP_SUMMARY=("${SCANNED_DISABLED[@]}")

    if [[ ${#SCANNED_ENABLED[@]} -eq 0 ]]; then
        err "cicd/app/ 下没有任何 STATE=on 的子系统，至少需要启用一个子系统（例如 baosys-manager）。"
        exit 1
    fi

    ${SUDO} rm -f "${RUNTIME_DIR}"/nginx/subsystems/*.conf

    local chown_targets=("${RUNTIME_DIR}/jenkins_home" "${RUNTIME_DIR}/cache" "${RUNTIME_DIR}/logs" "${RUNTIME_DIR}/nginx" "${RUNTIME_DIR}/state")
    local entry padded_order raw_order rel_dir route_line
    for entry in "${SCANNED_ENABLED[@]}"; do
        IFS='|' read -r padded_order APP_NAME APP_DIR <<< "${entry}"
        raw_order="$((10#${padded_order}))"
        APP_ENV_FILE="${APP_DIR}/config-info.env"
        ENABLED_APP_SUMMARY+=("${APP_NAME} (ORDER=${raw_order})")

        ORDER="" STATE="" RUNTIME_DIRS="" HOST_PORTS="" SERVICES="" MAVEN_JARS=""
        DOCKER_IMAGES="" HEALTH_CHECKS="" ENTRY_ROUTES="" OIDC_DISCOVERY_PATH="" REQUIRED_ENV_VARS=""
        load_env_file "${APP_ENV_FILE}"

        register_declared_host_ports "${HOST_PORTS}" "${NAMESPACE}-app"

        while IFS= read -r rel_dir; do
            if [[ -n "${rel_dir}" ]]; then
                ${SUDO} mkdir -p "${RUNTIME_DIR}/${rel_dir}"
                # logs/ 已在统一授权列表中，其余数据目录单独加入（避免触碰中间件的 data/postgres、data/redis 等属主）
                [[ "${rel_dir}" == logs/* ]] || chown_targets+=("${RUNTIME_DIR}/${rel_dir}")
            fi
        done < <(split_csv_lines "${RUNTIME_DIRS}")

        if [[ -f "${APP_DIR}/init.sh" ]]; then
            log "初始化子系统 [${APP_NAME}] (ORDER=${raw_order})..."
            # shellcheck disable=SC1090
            source "${APP_DIR}/init.sh"
        else
            log "已加载子系统 [${APP_NAME}] (ORDER=${raw_order})。"
        fi

        if [[ -f "${APP_DIR}/nginx.conf" ]]; then
            local target_conf
            target_conf="$(printf '%s/nginx/subsystems/%04d-%s.conf' "${RUNTIME_DIR}" "${raw_order}" "${APP_NAME}")"
            ${SUDO} cp -f "${APP_DIR}/nginx.conf" "${target_conf}"
        fi

        while IFS= read -r route_line; do
            [[ -n "${route_line}" ]] && APP_ENTRY_ROUTES+=("${route_line}")
        done < <(split_csv_lines "${ENTRY_ROUTES}")
    done

    # 一次性统一增量授权给 UID 1000（不触碰中间件的 data/postgres、data/redis 等属主）
    ${SUDO} find "${chown_targets[@]}" \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +

    # 配置文件归宿主机运维用户读写、GID 1000（Jenkins 容器）只读、其他本地用户无权限
    local host_uid ef
    host_uid="$(id -u "${SUDO_USER:-root}" 2>/dev/null || echo 0)"
    for ef in "${MANAGED_ENV_FILES[@]}"; do
        if [[ -f "${ef}" ]]; then
            ${SUDO} chown "${host_uid}:1000" "${ef}"
            ${SUDO} chmod 640 "${ef}"
        fi
    done
}

# ------------------------------------------------------------------------------
# Step 6: 按需构建并启动定制 Jenkins 容器（无变更时不重启现有实例）
# ------------------------------------------------------------------------------
deploy_jenkins() {
    local compose_file="${CICD_DIR}/jenkins/docker-compose.jenkins.yml"
    local gw_env_file="${CICD_DIR}/gateway/config-info.env"
    local build_hash_file="${RUNTIME_DIR}/state/jenkins-build.hash"
    local config_hash_file="${RUNTIME_DIR}/state/jenkins-config.hash"
    local build_hash config_hash prev_build_hash prev_config_hash running_id
    local need_build="false" need_recreate="false"

    local compose_env_args=(--env-file "${ENV_FILE}")
    local hash_files=("${ENV_FILE}" "${compose_file}" "${CICD_DIR}/jenkins/casc.yaml" "${CICD_DIR}/pipeline/Jenkinsfile")
    if [[ -f "${gw_env_file}" ]]; then
        compose_env_args+=(--env-file "${gw_env_file}")
        hash_files+=("${gw_env_file}")
    fi

    build_hash="$({ printf 'USE_CN_MIRRORS=%s\nMAVEN_JDK_IMAGE=%s\nDOCKER_CLI_IMAGE=%s\nJENKINS_IMAGE=%s\n' \
        "${USE_CN_MIRRORS:-true}" "${MAVEN_JDK_IMAGE:-maven:3.9-eclipse-temurin-25}" \
        "${DOCKER_CLI_IMAGE:-docker:27-cli}" "${JENKINS_IMAGE:-jenkins/jenkins:lts-jdk21}"; \
        cat_files "${CICD_DIR}/jenkins/Dockerfile" "${CICD_DIR}/jenkins/plugins.txt" "${CICD_DIR}/jenkins/settings.xml"; } | calc_hash)"
    config_hash="$(cat_files "${hash_files[@]}" | calc_hash)"
    prev_build_hash="$(read_state "${build_hash_file}")"
    prev_config_hash="$(read_state "${config_hash_file}")"

    if ! ${SUDO} docker image inspect "${IMAGE_PREFIX}-jenkins:lts" >/dev/null 2>&1 || [[ "${build_hash}" != "${prev_build_hash}" ]]; then
        need_build="true"
    fi
    running_id="$(run_compose_clean "${compose_env_args[@]}" -f "${compose_file}" ps -q --status running baosys-jenkins 2>/dev/null || true)"
    [[ "${config_hash}" != "${prev_config_hash}" ]] && need_recreate="true"

    if [[ "${need_build}" == "false" && "${need_recreate}" == "false" && -n "${running_id}" ]]; then
        log "Jenkins 镜像与配置无变化，保持当前运行中实例 (命名空间: ${NAMESPACE}-jenkins，不中断现有任务)。"
    else
        local up_args=(up -d)
        if [[ "${need_build}" == "true" ]]; then
            up_args+=(--build)
            log "构建并启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins，DOCKER_GID=${DOCKER_GID})..."
        elif [[ "${need_recreate}" == "true" && -n "${running_id}" ]]; then
            log "检测到配置或流水线变更，跳过镜像重建并更新 Jenkins 容器..."
        else
            log "启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins，DOCKER_GID=${DOCKER_GID})..."
        fi
        [[ "${need_recreate}" == "true" && -n "${running_id}" ]] && up_args+=(--force-recreate)
        run_compose_clean "${compose_env_args[@]}" -f "${compose_file}" "${up_args[@]}"
    fi

    log "等待 Jenkins 服务启动 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local elapsed=0 max_wait=150 code=""
    while [[ ${elapsed} -lt ${max_wait} ]]; do
        if command -v curl >/dev/null 2>&1; then
            code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${JENKINS_PORT}/login" || true)"
        else
            code="$(run_compose_clean "${compose_env_args[@]}" -f "${compose_file}" \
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

    err "Jenkins 在 ${max_wait}s 内未就绪，请检查日志：docker compose ${compose_env_args[*]} -f ${compose_file} logs --tail 100"
    exit 1
}

# ------------------------------------------------------------------------------
# Step 7: 输出部署摘要与后续手动构建指引
# ------------------------------------------------------------------------------
print_summary() {
    local git_repo_display="（未配置）"
    if [[ -n "${GIT_REPO_URL:-}" ]]; then
        git_repo_display="${GIT_REPO_URL} (${WATCH_BRANCH:-未指定})"
    fi
    local trigger_display="${TRIGGER_MODE}"
    if [[ "${TRIGGER_MODE}" == "both" || "${TRIGGER_MODE}" == "poll" ]]; then
        trigger_display="${TRIGGER_MODE}（轮询: ${POLL_SCM_CRON}）"
    fi

    local mw_display="（无）" mw_off_display="（无）" enabled_display="（无）" disabled_display="（无）"
    [[ ${#LOADED_MIDDLEWARES[@]} -gt 0 ]] && mw_display="$(IFS=', '; echo "${LOADED_MIDDLEWARES[*]}")"
    [[ ${#DISABLED_MIDDLEWARES[@]} -gt 0 ]] && mw_off_display="$(IFS=', '; echo "${DISABLED_MIDDLEWARES[*]}")"
    [[ ${#ENABLED_APP_SUMMARY[@]} -gt 0 ]] && enabled_display="$(IFS=', '; echo "${ENABLED_APP_SUMMARY[*]}")"
    [[ ${#DISABLED_APP_SUMMARY[@]} -gt 0 ]] && disabled_display="$(IFS=', '; echo "${DISABLED_APP_SUMMARY[*]}")"

    cat <<EOF

================================================================================
  BaoSys 单机 CI/CD 环境与 Jenkins 部署完成！
================================================================================
  0. 实例隔离与模块化状态 :
     CI/CD 目录       : ${CICD_DIR}（运行时数据: ${RUNTIME_DIR}）
     Docker 命名空间  : ${NAMESPACE}-jenkins / ${NAMESPACE}-mw / ${NAMESPACE}-app
     Docker 网络      : ${DOCKER_NETWORK_NAME} (${SUBNET_CIDR}, Nginx IP: ${NGINX_STATIC_IP})
     本地镜像前缀     : ${IMAGE_PREFIX}-*
     已启用中间件     : ${mw_display}
     未启用中间件     : ${mw_off_display}
     已启用子系统     : ${enabled_display}
     未启用子系统     : ${disabled_display}

  1. Jenkins 访问地址 : http://${SERVER_HOST}:${JENKINS_PORT}
     管理员账号       : ${JENKINS_ADMIN_USER}
     管理员密码       : ${JENKINS_ADMIN_PASSWORD}
     流水线 / 轮询器  : baosys-deploy / baosys-branch-poller（触发模式: ${TRIGGER_MODE}）

  2. Git 仓库与宿主机凭证热挂载（支持 SSH / HTTP / HTTPS，无需配置明文密码）:
     仓库地址 / 分支  : ${git_repo_display}
     触发模式         : ${trigger_display}
     SSH 密钥挂载     : ${HOST_HOME}/.ssh -> /var/jenkins_home/.ssh (ro)
     HTTP(S) 凭证挂载 : ${HOST_HOME}/.config/git -> /var/jenkins_home/.config/git (ro)
     凭证状态         : ${HOST_GIT_CRED_NOTE}
     全局配置文件     : ${ENV_FILE}

  3. 下一步操作（首次构建由您手动触发）:
     (1) 若使用 HTTP/HTTPS 私有仓库，在宿主机执行一次缓存凭证（完成后 Jenkins 实时生效，无需重启）：
         git config --global credential.helper store
         git ls-remote ${GIT_REPO_URL:-<你的Git仓库地址>}   # 输入一次账号密码即可
         （若使用 SSH，确保 ${HOST_HOME}/.ssh 下已有无口令密钥且宿主机执行过一次 git ls-remote 写入 known_hosts）
     (2) 登录 Jenkins http://${SERVER_HOST}:${JENKINS_PORT} -> 进入 baosys-deploy -> 点击 Build with Parameters 拉起首个版本。
EOF
    if [[ -n "${GIT_REPO_URL:-}" && ( "${TRIGGER_MODE}" == "both" || "${TRIGGER_MODE}" == "webhook" ) ]]; then
        cat <<EOF

  4. Webhook 推送触发（支持 Gitea/Gitee/GitHub/GitLab）:
     目标 URL         : http://${SERVER_HOST}:${JENKINS_PORT}/generic-webhook-trigger/invoke?token=${WEBHOOK_TOKEN}
     方法 / 类型      : POST | application/json | 触发事件: Push
     提示             : 无公网 IP 时无需配置 Webhook，定时轮询会自动触发。
EOF
    fi
    cat <<EOF

  5. 应用统一访问入口与模块信息（首次构建部署上线后可用）:
EOF
    local item label value
    for item in "${APP_ENTRY_ROUTES[@]}"; do
        label="${item%%|*}"
        value="${item#*|}"
        printf '     %-16s : %s%s\n' "${label}" "${APP_PUBLIC_ORIGIN}" "${value}"
    done
    for item in "${MODULE_SUMMARY_NOTES[@]}"; do
        label="${item%%|*}"
        value="${item#*|}"
        printf '     %-16s : %s\n' "${label}" "${value}"
    done
    cat <<EOF
     网关配置         : ${CICD_DIR}/gateway/config-info.env（修改 APP_HTTP_PORT 等入口配置）
     中间件配置目录   : ${CICD_DIR}/middleware/*/config-info.env（ORDER / STATE / EXPOSE_PORT）
     子系统配置目录   : ${CICD_DIR}/app/*/config-info.env（ORDER / STATE / 模块配置）
================================================================================
EOF
}

main() {
    load_and_check_config
    ensure_docker
    init_runtime_and_network
    init_middlewares
    init_apps
    deploy_jenkins
    print_summary
}

main "$@"
