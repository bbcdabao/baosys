#!/usr/bin/env bash
# ==============================================================================
# BaoSys 单机 CI/CD 与应用运行环境一键卸载脚本
# 职责：停止并删除当前实例的所有 Docker 容器、本地构建镜像、隔离网络及 runtime/ 数据目录；
#       保留所有 config-info.env 配置文件，不影响宿主机 Docker 服务、公共基础镜像及其他实例。
# 用法：sudo bash cicd/uninstall-cicd.sh [-y|--yes]
# ==============================================================================
set -Eeuo pipefail

CICD_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
DEFAULT_REPO_ROOT="$(cd -- "${CICD_DIR}/.." && pwd -P)"
RUNTIME_DIR="${CICD_DIR}/runtime"
ENV_FILE="${CICD_DIR}/config-info.env"
AUTO_CONFIRM="false"

log()  { echo -e "\033[1;32m[BAOSYS-CICD]\033[0m $*"; }
warn() { echo -e "\033[1;33m[WARN]\033[0m $*"; }
err()  { echo -e "\033[1;31m[ERROR]\033[0m $*" >&2; }

while [[ $# -gt 0 ]]; do
    case "$1" in
        -y|--yes)
            AUTO_CONFIRM="true"
            shift
            ;;
        -h|--help)
            cat <<'EOF'
BaoSys 单机 CI/CD 与应用运行环境一键卸载脚本

用法：
  sudo bash cicd/uninstall-cicd.sh          # 交互确认后完全卸载当前实例
  sudo bash cicd/uninstall-cicd.sh -y       # 跳过交互确认直接卸载

清理范围（仅限当前实例命名空间，不误伤宿主机其他项目）：
  1. 停止并删除当前实例的应用、中间件与 Jenkins 容器（${NAMESPACE}-app / ${NAMESPACE}-mw / ${NAMESPACE}-jenkins）
  2. 删除当前实例本地构建产生的所有镜像（${IMAGE_PREFIX}-*）
  3. 删除当前实例的 Docker 隔离网络（${DOCKER_NETWORK_NAME}）
  4. 彻底删除 cicd/runtime/（含数据库数据、Jenkins 历史、密钥与缓存）
  *  保留 cicd/config-info.env 及各子模块 config-info.env，不卸载宿主机 Docker 及公共基础镜像
EOF
            exit 0
            ;;
        *)
            err "不支持的参数: $1（仅支持 -y / --yes / -h / --help）"
            exit 1
            ;;
    esac
done

SUDO=""
if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    command -v sudo >/dev/null 2>&1 || { err "当前非 root 用户且未安装 sudo，请使用 root 运行本脚本。"; exit 1; }
    SUDO="sudo"
fi

sanitize_namespace() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9_-]+/-/g; s/^[^a-z0-9]+//; s/[-_]+$//'; }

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
    done < <(${SUDO} cat "$1")
}

resolve_target() {
    local script_cicd_dir="${CICD_DIR}" default_ns=""
    if ${SUDO} test -f "${ENV_FILE}"; then
        load_env_file "${ENV_FILE}"
        CICD_DIR="${script_cicd_dir}"
    fi

    if [[ "$(basename "${CICD_DIR}")" == "cicd" && "$(basename "${DEFAULT_REPO_ROOT}")" != "/" ]]; then
        default_ns="$(sanitize_namespace "$(basename "${DEFAULT_REPO_ROOT}")")"
    else
        default_ns="$(sanitize_namespace "$(basename "${CICD_DIR}")")"
    fi
    NAMESPACE="$(sanitize_namespace "${NAMESPACE:-${default_ns}}")"
    [[ -n "${NAMESPACE}" ]] || { err "无法确定实例命名空间 NAMESPACE，已中止卸载。"; exit 1; }
    IMAGE_PREFIX="$(sanitize_namespace "${IMAGE_PREFIX:-${NAMESPACE}}")"
    [[ -n "${IMAGE_PREFIX}" ]] || { err "无法确定镜像前缀 IMAGE_PREFIX，已中止卸载。"; exit 1; }
    DOCKER_NETWORK_NAME="${DOCKER_NETWORK_NAME:-${NAMESPACE}-net}"
}

confirm_uninstall() {
    cat <<EOF

================================================================================
  即将完全卸载当前 BaoSys CI/CD 实例（保留 config-info.env，不影响宿主机其他项目）
================================================================================
  CI/CD 目录     : ${CICD_DIR}
  容器命名空间   : ${NAMESPACE}-jenkins / ${NAMESPACE}-mw / ${NAMESPACE}-app
  删除本地镜像   : ${IMAGE_PREFIX}-*
  删除隔离网络   : ${DOCKER_NETWORK_NAME}
  彻底删除目录   : ${RUNTIME_DIR}（含数据库数据、Jenkins 历史、JWT 密钥与缓存）
  保留配置文件   : ${ENV_FILE} 及各子模块 config-info.env
================================================================================
EOF
    if [[ "${AUTO_CONFIRM}" == "true" ]]; then
        return 0
    fi
    local answer=""
    read -r -p "此操作不可恢复，确认卸载请输入 yes: " answer
    if [[ "${answer}" != "yes" ]]; then
        log "已取消卸载。"
        exit 0
    fi
}

cleanup_docker_resources() {
    if ! command -v docker >/dev/null 2>&1 || ! ${SUDO} docker info >/dev/null 2>&1; then
        warn "未检测到运行中的 Docker 服务，跳过容器、镜像与网络清理。"
        return 0
    fi

    # 1. 停止并删除当前实例全部容器、关联卷与 Compose 默认网络（按项目标签精准匹配）
    local proj="" cids=() vols=() nets=()
    for proj in "${NAMESPACE}-app" "${NAMESPACE}-mw" "${NAMESPACE}-jenkins"; do
        mapfile -t cids < <(${SUDO} docker ps -aq --filter "label=com.docker.compose.project=${proj}" 2>/dev/null || true)
        if [[ ${#cids[@]} -gt 0 ]]; then
            log "停止并删除容器 [${proj}]（共 ${#cids[@]} 个）..."
            ${SUDO} docker rm -f "${cids[@]}" >/dev/null
        fi
        mapfile -t vols < <(${SUDO} docker volume ls -q --filter "label=com.docker.compose.project=${proj}" 2>/dev/null || true)
        if [[ ${#vols[@]} -gt 0 ]]; then
            log "删除关联卷 [${proj}]（共 ${#vols[@]} 个）..."
            ${SUDO} docker volume rm -f "${vols[@]}" >/dev/null || true
        fi
        mapfile -t nets < <(${SUDO} docker network ls -q --filter "label=com.docker.compose.project=${proj}" 2>/dev/null || true)
        if [[ ${#nets[@]} -gt 0 ]]; then
            log "删除项目网络 [${proj}]（共 ${#nets[@]} 个）..."
            ${SUDO} docker network rm "${nets[@]}" >/dev/null 2>&1 || true
        fi
    done

    # 2. 删除当前实例本地构建产生的所有镜像（${IMAGE_PREFIX}-*）
    local img_refs=() img_ids=()
    mapfile -t img_refs < <(${SUDO} docker images --filter "reference=${IMAGE_PREFIX}-*" --format '{{.Repository}}:{{.Tag}}' 2>/dev/null | grep -v '<none>' | sort -u || true)
    if [[ ${#img_refs[@]} -gt 0 ]]; then
        log "删除本地构建镜像 [${IMAGE_PREFIX}-*]（共 ${#img_refs[@]} 个标签）..."
        ${SUDO} docker rmi -f "${img_refs[@]}" >/dev/null || true
    fi
    mapfile -t img_ids < <(${SUDO} docker images --filter "reference=${IMAGE_PREFIX}-*" -q 2>/dev/null | sort -u || true)
    if [[ ${#img_ids[@]} -gt 0 ]]; then
        ${SUDO} docker rmi -f "${img_ids[@]}" >/dev/null || true
    fi

    # 3. 删除当前实例隔离网络
    if ${SUDO} docker network inspect "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
        log "删除 Docker 隔离网络 [${DOCKER_NETWORK_NAME}]..."
        if ! ${SUDO} docker network rm "${DOCKER_NETWORK_NAME}" >/dev/null 2>&1; then
            warn "未能删除网络 [${DOCKER_NETWORK_NAME}]，请检查是否仍有外部容器挂载到该网络。"
        fi
    fi
}

cleanup_runtime_dir() {
    if [[ -z "${RUNTIME_DIR}" || "${RUNTIME_DIR}" == "/" || "${RUNTIME_DIR}" != "${CICD_DIR}/runtime" ]]; then
        err "检测到异常的 RUNTIME_DIR (${RUNTIME_DIR})，已拒绝删除。"
        exit 1
    fi
    if ${SUDO} test -d "${RUNTIME_DIR}"; then
        log "彻底删除运行时目录: ${RUNTIME_DIR}..."
        ${SUDO} rm -rf "${RUNTIME_DIR}"
    else
        log "运行时目录不存在，无需删除: ${RUNTIME_DIR}"
    fi
}

main() {
    resolve_target
    confirm_uninstall
    cleanup_docker_resources
    cleanup_runtime_dir
    log "卸载完成！配置文件已保留: ${ENV_FILE} 及各子模块 config-info.env（如需重新部署，直接执行 sudo bash ${CICD_DIR}/install-cicd.sh）。"
}

main "$@"
