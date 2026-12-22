#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD + 运行环境一键部署脚本（原地执行，精简版）
# 职责：检测/安装 Docker、初始化目录与密钥、创建隔离网络、启动数据库与 Jenkins；
#       安装完成后即止，首版构建由用户在 Jenkins 页面手动触发。
# ==============================================================================
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
CICD_DIR="${SCRIPT_DIR}"
DEFAULT_REPO_ROOT="$(cd -- "${SCRIPT_DIR}/.." && pwd -P)"
RUNTIME_DIR="${CICD_DIR}/runtime"
ENV_FILE="${CICD_DIR}/cicd.env"

OVERRIDE_REPO="" OVERRIDE_BRANCH="" OVERRIDE_TRIGGER=""
OVERRIDE_EXPOSE_PG="" OVERRIDE_PG_PORT="" OVERRIDE_ENABLE_AI=""
SKIP_DB_INIT="false"
EXPOSE_POSTGRES_PORT="false" POSTGRES_HOST_PORT="5432"
HOST_HOME="" HOST_GIT_CRED_NOTE=""
AUTO_ORIGIN_USED="false"
DETECTED_GIT_URL="" DETECTED_GIT_BRANCH=""

usage() {
    cat <<'EOF'
BaoSys 单机 CI/CD + 运行环境一键部署脚本（原地执行）
用法：
  sudo bash cicd/install-cicd.sh [--repo <仓库地址>] [--branch <分支名>]
                                 [--trigger <both|webhook|poll|manual>]
                                 [--enable-ai | --disable-ai]
                                 [--expose-pg | --expose-pg-port <端口> | --no-expose-pg]
                                 [--skip-db-init]
说明：
  1. 本脚本直接在当前 cicd/ 目录原地运行，运行时数据统一存放于 cicd/runtime/。
  2. 运行前需先在当前脚本目录准备好 cicd.env（可从 cicd.env.example 复制）。
  3. 支持任意 Git 协议（SSH / HTTP / HTTPS），直接只读挂载宿主机 ~/.ssh 与 ~/.config/git 到 Jenkins 容器，
     安装完 Jenkins 后随时在宿主机放密钥或执行一次 git pull 缓存凭证即可实时生效，无需重跑本脚本。
  4. 本脚本安装并启动 Jenkins 后即结束，首个版本请登录 Jenkins 页面手动点击 Build。
  5. 内置 PostgreSQL 统一默认使用 pgvector/pgvector:pg17（端口默认不对外暴露，可通过 --expose-pg 开启）。
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --repo)             OVERRIDE_REPO="${2:?--repo 需要指定 Git 仓库地址}"; shift 2 ;;
        --branch)           OVERRIDE_BRANCH="${2:?--branch 需要指定分支名}"; shift 2 ;;
        --trigger)          OVERRIDE_TRIGGER="${2:?--trigger 需要指定 both / webhook / poll / manual}"; shift 2 ;;
        --enable-ai)        OVERRIDE_ENABLE_AI="true"; shift ;;
        --disable-ai)       OVERRIDE_ENABLE_AI="false"; shift ;;
        --expose-pg)        OVERRIDE_EXPOSE_PG="true"; shift ;;
        --expose-pg-port)   OVERRIDE_EXPOSE_PG="true"; OVERRIDE_PG_PORT="${2:?--expose-pg-port 需要指定宿主机端口}"; shift 2 ;;
        --no-expose-pg)     OVERRIDE_EXPOSE_PG="false"; shift ;;
        --skip-db-init)     SKIP_DB_INIT="true"; shift ;;
        -y|--yes)           shift ;; # 保留兼容参数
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
cat_files() { ${SUDO} cat "$@"; }

calc_hash() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum | awk '{print $1}'
    else
        cksum | awk '{print $1 "-" $2}'
    fi
}

read_state()  { [[ -f "$1" ]] && cat_files "$1" 2>/dev/null | tr -d '\r\n' || true; }
write_state() { printf '%s\n' "$2" | ${SUDO} tee "$1" >/dev/null; ${SUDO} chown 1000:1000 "$1"; }

trim_str() { printf '%s' "$1" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'; }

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

validate_port() {
    if [[ ! "$1" =~ ^[0-9]+$ ]] || (( $1 < 1 || $1 > 65535 )); then
        err "$2 必须是 1~65535 之间的整数端口，当前值: $1"
        exit 1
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
        err "宿主机目录 HOST_HOME=${HOST_HOME} 不存在，请在 cicd.env 中检查 HOST_HOME 配置。"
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
        # 预先占位空文件：后续在宿主机执行 git config --global credential.helper store && git pull 时，
        # Git 会原生自动写入 ~/.config/git/credentials，容器内秒级热生效。
        ${SUDO} touch "${target_cred}"
        ${SUDO} chown "${owner}" "${target_cred}"
        ${SUDO} chmod 600 "${target_cred}"
        HOST_GIT_CRED_NOTE="已初始化空凭证文件 (${target_cred}，宿主机 git pull 缓存后实时生效)"
    fi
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
    local file="$1" line key val
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line%$'\r'}"
        [[ "${line}" =~ ^[[:space:]]*(#|$) ]] && continue
        if [[ "${line}" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
            key="${BASH_REMATCH[2]}"
            val="${BASH_REMATCH[3]}"
            [[ "${val}" =~ ^\"(.*)\"$ || "${val}" =~ ^\'(.*)\'$ ]] && val="${BASH_REMATCH[1]}"
            export "${key}=${val}"
        fi
    done < <(if [[ -r "${file}" ]]; then cat "${file}"; else ${SUDO} cat "${file}"; fi)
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
    local compose_files=(-f "${CICD_DIR}/deploy/docker-compose.app.yml")
    if [[ "${BUNDLED_POSTGRES:-true}" == "true" && "${EXPOSE_POSTGRES_PORT:-false}" == "true" && -f "${CICD_DIR}/deploy/docker-compose.pg-port.yml" ]]; then
        compose_files+=(-f "${CICD_DIR}/deploy/docker-compose.pg-port.yml")
    fi
    (
        unset APP_VERSION 2>/dev/null || true
        ${SUDO} docker compose \
            --env-file "${ENV_FILE}" \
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
    err "端口 ${port} (${label}) 已被其他进程占用，安装已中止！请先释放端口或在 ${ENV_FILE} 中修改 ${label}。"
    exit 1
}

precheck() {
    if [[ ! -f "${ENV_FILE}" ]]; then
        err "未找到配置文件: ${ENV_FILE}。请先复制模板并修改配置：cp ${CICD_DIR}/cicd.env.example ${ENV_FILE}"
        exit 1
    fi

    local env_cn="" env_jport="" env_aport="" env_ns="" env_bundled_pg="" env_expose_pg="" env_pg_port=""
    env_cn="$(read_env_value "${ENV_FILE}" "USE_CN_MIRRORS")"
    env_jport="$(read_env_value "${ENV_FILE}" "JENKINS_PORT")"
    env_aport="$(read_env_value "${ENV_FILE}" "APP_HTTP_PORT")"
    env_ns="$(read_env_value "${ENV_FILE}" "NAMESPACE")"
    env_bundled_pg="$(read_env_value "${ENV_FILE}" "BUNDLED_POSTGRES")"
    env_expose_pg="$(read_env_value "${ENV_FILE}" "EXPOSE_POSTGRES_PORT")"
    env_pg_port="$(read_env_value "${ENV_FILE}" "POSTGRES_HOST_PORT")"

    USE_CN_MIRRORS="${env_cn:-${USE_CN_MIRRORS:-true}}"
    JENKINS_PORT="${JENKINS_PORT:-${env_jport:-20000}}"
    APP_HTTP_PORT="${APP_HTTP_PORT:-${env_aport:-8080}}"
    BUNDLED_POSTGRES="${env_bundled_pg:-true}"
    EXPOSE_POSTGRES_PORT="${OVERRIDE_EXPOSE_PG:-${env_expose_pg:-false}}"
    POSTGRES_HOST_PORT="${OVERRIDE_PG_PORT:-${env_pg_port:-5432}}"
    NAMESPACE="$(sanitize_namespace "${env_ns:-$(derive_default_namespace)}")"

    if [[ -z "${NAMESPACE}" ]]; then
        err "无法从当前目录 [${CICD_DIR}] 推导合法的 Docker 命名空间，请在 cicd.env 中手动指定 NAMESPACE（英文/数字）。"
        exit 1
    fi
    log "CI/CD 运行目录: ${CICD_DIR} | Docker 命名空间: ${NAMESPACE}"

    validate_port "${JENKINS_PORT}" "JENKINS_PORT"
    validate_port "${APP_HTTP_PORT}" "APP_HTTP_PORT"
    if [[ "${JENKINS_PORT}" == "${APP_HTTP_PORT}" ]]; then
        err "JENKINS_PORT (${JENKINS_PORT}) 与 APP_HTTP_PORT (${APP_HTTP_PORT}) 不能相同。"
        exit 1
    fi
    check_port_available "${JENKINS_PORT}" "JENKINS_PORT" "${NAMESPACE}-jenkins"
    check_port_available "${APP_HTTP_PORT}" "APP_HTTP_PORT" "${NAMESPACE}-app"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        validate_port "${POSTGRES_HOST_PORT}" "POSTGRES_HOST_PORT"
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
# Step 2: 原地初始化运行时目录与同步命令行覆盖参数
# ------------------------------------------------------------------------------
init_runtime() {
    log "原地初始化运行时目录: ${RUNTIME_DIR}"
    ${SUDO} mkdir -p \
        "${RUNTIME_DIR}/jenkins_home" \
        "${RUNTIME_DIR}"/cache/{m2,npm} \
        "${RUNTIME_DIR}"/data/{keys,postgres,ai-kb} \
        "${RUNTIME_DIR}"/logs/{baosys-manager,baosys-manager-web,baosys-ai,baosys-ai-web,nginx} \
        "${RUNTIME_DIR}/state"

    # 仅转换确实含 Windows CRLF 的文件，避免无条件重写破坏文件 mtime 与构建缓存
    local crlf_files=() f
    while IFS= read -r -d '' f; do crlf_files+=("${f}"); done < <(
        LC_ALL=C grep -IlZr $'\r' "${CICD_DIR}/jenkins" "${CICD_DIR}/deploy" "${CICD_DIR}/pipeline" "${CICD_DIR}/scripts" "${ENV_FILE}" 2>/dev/null || true
    )
    if [[ ${#crlf_files[@]} -gt 0 ]]; then
        log "检测到 ${#crlf_files[@]} 个含 CRLF 行尾的配置文件，自动转换为 LF..."
        ${SUDO} sed -i 's/\r$//' "${crlf_files[@]}"
    fi

    set_env_value "${ENV_FILE}" "CICD_DIR" "${CICD_DIR}"
    set_env_value "${ENV_FILE}" "NAMESPACE" "${NAMESPACE}"

    local kv key val
    for kv in \
        "GIT_REPO_URL=${OVERRIDE_REPO}" \
        "WATCH_BRANCH=${OVERRIDE_BRANCH}" \
        "TRIGGER_MODE=${OVERRIDE_TRIGGER}" \
        "ENABLE_AI=${OVERRIDE_ENABLE_AI}" \
        "EXPOSE_POSTGRES_PORT=${OVERRIDE_EXPOSE_PG}" \
        "POSTGRES_HOST_PORT=${OVERRIDE_PG_PORT}"; do
        key="${kv%%=*}"; val="${kv#*=}"
        if [[ -n "${val}" ]]; then
            log "按参数设置 ${key}=${val}"
            set_env_value "${ENV_FILE}" "${key}" "${val}"
        fi
    done

    if [[ ! -f "${RUNTIME_DIR}/state/release.env" ]]; then
        write_state "${RUNTIME_DIR}/state/release.env" "APP_VERSION=latest"
    fi
}

# ------------------------------------------------------------------------------
# Step 3: 加载配置、准备宿主机凭证挂载目录、补齐随机强密码
# ------------------------------------------------------------------------------
load_and_validate_env() {
    local script_cicd_dir="${CICD_DIR}"
    load_env_file "${ENV_FILE}"
    CICD_DIR="${script_cicd_dir}"

    GIT_REPO_URL="$(trim_str "${GIT_REPO_URL:-}")"
    WATCH_BRANCH="$(trim_str "${WATCH_BRANCH:-}")"
    TRIGGER_MODE="$(trim_str "${TRIGGER_MODE:-}")"

    # 1. 确定 GIT_REPO_URL 与 WATCH_BRANCH（支持 SSH / HTTP / HTTPS，不做协议限制）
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

    # 2. 校验触发模式（留空默认 manual）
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

    # 3. 准备宿主机 ~/.ssh 与 ~/.config/git 目录（直接只读挂载进 Jenkins 容器，热生效）
    prepare_host_git_dirs

    set_env_value "${ENV_FILE}" "HOST_HOME" "${HOST_HOME}"
    set_env_value "${ENV_FILE}" "GIT_REPO_URL" "${GIT_REPO_URL}"
    set_env_value "${ENV_FILE}" "WATCH_BRANCH" "${WATCH_BRANCH}"
    set_env_value "${ENV_FILE}" "TRIGGER_MODE" "${TRIGGER_MODE}"

    # 4. 探测本机地址并维护对外公开 Origin（80 端口自动省略 :80，自定义域名保留不覆盖）
    if [[ -z "${SERVER_HOST:-}" || "${SERVER_HOST}" == "CHANGE_ME" ]]; then
        SERVER_HOST="$(detect_host_ip)"
        if [[ -z "${SERVER_HOST}" ]]; then
            SERVER_HOST="127.0.0.1"
            warn "未能自动探测本机 IP，暂设为 127.0.0.1，请按需修改 ${ENV_FILE} 中的 SERVER_HOST。"
        else
            log "自动探测到本机地址 SERVER_HOST=${SERVER_HOST}"
        fi
        set_env_value "${ENV_FILE}" "SERVER_HOST" "${SERVER_HOST}"
    fi

    JENKINS_PORT="${JENKINS_PORT:-20000}"
    APP_HTTP_PORT="${APP_HTTP_PORT:-8080}"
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
    set_env_value "${ENV_FILE}" "APP_PUBLIC_ORIGIN" "${APP_PUBLIC_ORIGIN}"
    if [[ "${AUTO_ORIGIN_USED}" == "true" ]]; then
        write_state "${RUNTIME_DIR}/state/auto-origin.state" "${APP_PUBLIC_ORIGIN}"
    else
        ${SUDO} rm -f "${RUNTIME_DIR}/state/auto-origin.state"
    fi

    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-$(derive_default_namespace)}")"
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"
    [[ -S /var/run/docker.sock ]] || { err "未检测到 /var/run/docker.sock，请确认 Docker 守护进程正常。"; exit 1; }
    DOCKER_GID="$(stat -c '%g' /var/run/docker.sock)"

    set_env_value "${ENV_FILE}" "NAMESPACE" "${NAMESPACE}"
    set_env_value "${ENV_FILE}" "IMAGE_PREFIX" "${IMAGE_PREFIX}"
    set_env_value "${ENV_FILE}" "DOCKER_NETWORK_NAME" "${DOCKER_NETWORK_NAME}"
    set_env_value "${ENV_FILE}" "DOCKER_GID" "${DOCKER_GID}"

    POLL_SCM_CRON="${POLL_SCM_CRON:-H/30 * * * *}"
    BUNDLED_POSTGRES="${BUNDLED_POSTGRES:-true}"
    EXPOSE_POSTGRES_PORT="${EXPOSE_POSTGRES_PORT:-false}"
    POSTGRES_HOST_PORT="${POSTGRES_HOST_PORT:-5432}"
    ENABLE_AI="${ENABLE_AI:-false}"
    USE_CN_MIRRORS="${USE_CN_MIRRORS:-true}"
    SUBNET_CIDR="${SUBNET_CIDR:-10.228.0.0/24}"
    NGINX_STATIC_IP="${NGINX_STATIC_IP:-10.228.0.10}"
    DB_NAME="${DB_NAME:-baosys_db}"
    DB_USERNAME="${DB_USERNAME:-baosys}"
    DB_PORT="${DB_PORT:-5432}"
    MANAGER_DB_SCHEMA="${MANAGER_DB_SCHEMA:-manager}"
    JENKINS_ADMIN_USER="${JENKINS_ADMIN_USER:-admin}"
    DEFAULT_ADMIN_USERNAME="${DEFAULT_ADMIN_USERNAME:-admin}"
    POSTGRES_IMAGE="${POSTGRES_IMAGE:-pgvector/pgvector:pg17}"

    if [[ ! "${EXPOSE_POSTGRES_PORT}" =~ ^(true|false)$ ]]; then
        err "EXPOSE_POSTGRES_PORT 仅支持 true 或 false，当前值: ${EXPOSE_POSTGRES_PORT}"
        exit 1
    fi
    if [[ ! "${ENABLE_AI}" =~ ^(true|false)$ ]]; then
        err "ENABLE_AI 仅支持 true 或 false，当前值: ${ENABLE_AI}"
        exit 1
    fi
    set_env_value "${ENV_FILE}" "EXPOSE_POSTGRES_PORT" "${EXPOSE_POSTGRES_PORT}"
    set_env_value "${ENV_FILE}" "POSTGRES_HOST_PORT" "${POSTGRES_HOST_PORT}"
    set_env_value "${ENV_FILE}" "ENABLE_AI" "${ENABLE_AI}"

    ensure_secret "${ENV_FILE}" "WEBHOOK_TOKEN" 32
    ensure_secret "${ENV_FILE}" "JENKINS_ADMIN_PASSWORD" 20
    ensure_secret "${ENV_FILE}" "DB_PASSWORD" 24
    ensure_secret "${ENV_FILE}" "DEFAULT_ADMIN_PASSWORD" 16 "Bao" "!"

    # 5. AI 智能中台密钥与 Nginx 路由联动
    if [[ "${ENABLE_AI}" == "true" ]]; then
        if [[ -z "${AI_CRYPTO_MASTER_KEY:-}" ]]; then
            AI_CRYPTO_MASTER_KEY="$(openssl rand -base64 32 2>/dev/null || head -c 32 /dev/urandom | base64 | tr -d '\n')"
            export AI_CRYPTO_MASTER_KEY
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

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ -n "${DB_HOST:-}" && "${DB_HOST}" != "baosys-postgres" && "${DB_HOST}" != "127.0.0.1" && "${DB_HOST}" != "localhost" ]]; then
            warn "当前启用内置 PostgreSQL，自动将 DB_HOST 从 [${DB_HOST}] 重置为 baosys-postgres。"
        fi
        DB_HOST="baosys-postgres"
        DB_PORT="5432"
        set_env_value "${ENV_FILE}" "DB_HOST" "${DB_HOST}"
        set_env_value "${ENV_FILE}" "DB_PORT" "${DB_PORT}"
    fi

    # APP_VERSION 统一由 runtime/state/release.env 管理，清除 cicd.env 中可能残留的值避免覆盖
    if ${SUDO} grep -qE "^[[:space:]]*APP_VERSION=" "${ENV_FILE}"; then
        ${SUDO} sed -i -E "/^[[:space:]]*APP_VERSION=/d" "${ENV_FILE}"
    fi

    ${SUDO} find "${RUNTIME_DIR}/jenkins_home" "${RUNTIME_DIR}/cache" "${RUNTIME_DIR}/logs" "${RUNTIME_DIR}/state" \
        \( ! -uid 1000 -o ! -gid 1000 \) -exec chown 1000:1000 {} +
    ${SUDO} chown 1000:1000 "${ENV_FILE}"
    ${SUDO} chmod 640 "${ENV_FILE}"

    load_env_file "${ENV_FILE}"
    CICD_DIR="${script_cicd_dir}"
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
    [[ -e "${key_file}" ]] && ${SUDO} rm -f "${key_file}"

    log "首次生成持久化 JWT 签名私钥: ${key_file}"
    ${SUDO} docker run --rm \
        -v "${RUNTIME_DIR}/data/keys:/keys" \
        -v "${CICD_DIR}/scripts:/scripts:ro" \
        "${MAVEN_JDK_IMAGE:-maven:3.9-eclipse-temurin-25}" \
        java /scripts/GenerateSigningKey.java /keys/signing-jwks.json
    ${SUDO} chown 1000:1000 "${key_file}"
    ${SUDO} chmod 640 "${key_file}"
}

# ------------------------------------------------------------------------------
# Step 5: 创建或校对独立 Docker 固定子网（冲突时自动顺延分配）
# ------------------------------------------------------------------------------
init_docker_network() {
    local actual_subnet="" prefix="" octet expected_proxy

    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        actual_subnet="$(${SUDO} docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}}{{end}}' "${DOCKER_NETWORK_NAME}" 2>/dev/null || true)"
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
    set_env_value "${ENV_FILE}" "SUBNET_CIDR" "${SUBNET_CIDR}"
    set_env_value "${ENV_FILE}" "NGINX_STATIC_IP" "${NGINX_STATIC_IP}"
    set_env_value "${ENV_FILE}" "GATEWAY_TRUSTED_PROXIES" "${GATEWAY_TRUSTED_PROXIES}"
    ${SUDO} chown 1000:1000 "${ENV_FILE}"
    ${SUDO} chmod 640 "${ENV_FILE}"
}

# ------------------------------------------------------------------------------
# Step 6: 启动内置 PostgreSQL (pgvector/pgvector:pg17) 或初始化外部数据库
# ------------------------------------------------------------------------------
init_postgres_db() {
    if [[ "${SKIP_DB_INIT}" == "true" ]]; then
        log "已跳过数据库自动初始化 (--skip-db-init)。"
        return 0
    fi

    if [[ "${BUNDLED_POSTGRES}" == "true" ]]; then
        if [[ "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
            log "启动内置隔离 PostgreSQL 17 容器 (${POSTGRES_IMAGE}，对外映射端口: ${POSTGRES_HOST_PORT}->5432)..."
        else
            log "启动内置隔离 PostgreSQL 17 容器 (${POSTGRES_IMAGE}，端口不对外暴露)..."
        fi
        if compose_app --profile bundled-db up -d --wait baosys-postgres; then
            log "内置 PostgreSQL 已就绪（库: ${DB_NAME}，表结构将由 Flyway 自动初始化）。"
        else
            err "内置 PostgreSQL 启动或就绪检查失败，请排查日志：docker compose --env-file ${ENV_FILE} --env-file ${RUNTIME_DIR}/state/release.env -f ${CICD_DIR}/deploy/docker-compose.app.yml logs --tail 80 baosys-postgres"
            exit 1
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
    local pg_image="${POSTGRES_IMAGE:-pgvector/pgvector:pg17}"
    if ! ${SUDO} docker image inspect "${pg_image}" >/dev/null 2>&1; then
        if ${SUDO} docker image inspect "postgres:17-alpine" >/dev/null 2>&1; then
            pg_image="postgres:17-alpine"
        elif ${SUDO} docker image inspect "postgres:16-alpine" >/dev/null 2>&1; then
            pg_image="postgres:16-alpine"
        fi
    fi

    local psql_cmd=(${SUDO} docker run --rm --network host -e "PGPASSWORD=${DB_PASSWORD}" -e "PGCONNECT_TIMEOUT=10" "${pg_image}" \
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
# Step 7: 按需构建并启动定制 Jenkins 容器（无变更时不重启现有实例）
# ------------------------------------------------------------------------------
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
            log "构建并启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins，DOCKER_GID=${DOCKER_GID})..."
        elif [[ "${need_recreate}" == "true" && -n "${running_id}" ]]; then
            log "检测到配置或流水线变更，跳过镜像重建并更新 Jenkins 容器..."
        else
            log "启动 Jenkins 容器 (命名空间: ${NAMESPACE}-jenkins，DOCKER_GID=${DOCKER_GID})..."
        fi
        [[ "${need_recreate}" == "true" && -n "${running_id}" ]] && up_args+=(--force-recreate)
        ${SUDO} docker compose --env-file "${ENV_FILE}" -f "${compose_file}" "${up_args[@]}"
    fi

    log "等待 Jenkins 服务启动 (http://127.0.0.1:${JENKINS_PORT}/login)..."
    local elapsed=0 max_wait=150 code=""
    while [[ ${elapsed} -lt ${max_wait} ]]; do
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

    err "Jenkins 在 ${max_wait}s 内未就绪，请检查日志：docker compose --env-file ${ENV_FILE} -f ${compose_file} logs --tail 100"
    exit 1
}

# ------------------------------------------------------------------------------
# Step 8: 输出部署摘要与后续手动构建指引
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
    local pg_expose_display="未对外暴露"
    if [[ "${BUNDLED_POSTGRES}" == "true" && "${EXPOSE_POSTGRES_PORT}" == "true" ]]; then
        pg_expose_display="已对外映射 ${SERVER_HOST}:${POSTGRES_HOST_PORT} -> 5432"
    elif [[ "${BUNDLED_POSTGRES}" != "true" ]]; then
        pg_expose_display="外部数据库"
    fi
    local ai_entry_display="未启用（ENABLE_AI=false）"
    if [[ "${ENABLE_AI}" == "true" ]]; then
        ai_entry_display="${APP_PUBLIC_ORIGIN}/baosys-ai/"
    fi

    cat <<EOF

================================================================================
  BaoSys 单机 CI/CD 环境与 Jenkins 部署完成！
================================================================================
  0. 实例隔离信息 :
     CI/CD 目录       : ${CICD_DIR}（运行时数据: ${RUNTIME_DIR}）
     Docker 命名空间  : ${NAMESPACE}-jenkins / ${NAMESPACE}-app
     Docker 网络      : ${DOCKER_NETWORK_NAME} (${SUBNET_CIDR}, Nginx IP: ${NGINX_STATIC_IP})
     本地镜像前缀     : ${IMAGE_PREFIX}-*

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
     配置文件         : ${ENV_FILE}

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

  5. 应用统一访问入口（首次构建部署上线后可用）:
     Manager 管理端   : ${APP_PUBLIC_ORIGIN}/baosys-manager/
     AI 智能中台      : ${ai_entry_display}
     初始管理员账号   : ${DEFAULT_ADMIN_USERNAME} / ${DEFAULT_ADMIN_PASSWORD}
     数据库           : BUNDLED_POSTGRES=${BUNDLED_POSTGRES} (${DB_HOST}:${DB_PORT}/${DB_NAME}, 镜像: ${POSTGRES_IMAGE}, 端口: ${pg_expose_display})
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
    print_summary
}

main "$@"
