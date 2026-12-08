#!/usr/bin/env bash
# ==============================================================================
# 快捷切换 BaoSys 流水线监控分支（及可选触发模式）脚本
# 用法：bash /opt/baosys-cicd/switch-branch.sh <新分支名> [both|webhook|poll]
# 示例：
#   bash /opt/baosys-cicd/switch-branch.sh dev
#   bash /opt/baosys-cicd/switch-branch.sh release/1.0 poll
# ==============================================================================
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
INSTALL_DIR="${INSTALL_DIR:-${SCRIPT_DIR}}"
if [[ ! -f "${INSTALL_DIR}/cicd.env" && -f "/opt/baosys-cicd/cicd.env" ]]; then
    INSTALL_DIR="/opt/baosys-cicd"
fi

NEW_BRANCH="${1:-}"
NEW_TRIGGER="${2:-}"

if [[ -z "${NEW_BRANCH}" ]]; then
    echo "用法: bash $0 <新分支名> [both|webhook|poll]"
    echo "示例: bash $0 dev"
    exit 1
fi

if [[ -n "${NEW_TRIGGER}" ]]; then
    case "${NEW_TRIGGER}" in
        both|webhook|poll) ;;
        *)
            echo "[ERROR] 触发模式仅支持 both / webhook / poll，当前值: ${NEW_TRIGGER}" >&2
            exit 1
            ;;
    esac
fi

SUDO=""
[[ "${EUID:-$(id -u)}" -ne 0 ]] && command -v sudo >/dev/null 2>&1 && SUDO="sudo"

ENV_FILE="${INSTALL_DIR}/cicd.env"
if [[ ! -f "${ENV_FILE}" ]]; then
    echo "[ERROR] 未找到配置文件: ${ENV_FILE}" >&2
    exit 1
fi

set_env_value() {
    local key="$1"
    local val="$2"
    local escaped_val
    escaped_val="$(printf '%s' "${val}" | sed 's/[&|\\]/\\&/g')"
    if grep -q "^${key}=" "${ENV_FILE}"; then
        ${SUDO} sed -i "s|^${key}=.*|${key}=${escaped_val}|" "${ENV_FILE}"
    else
        printf '%s=%s\n' "${key}" "${val}" | ${SUDO} tee -a "${ENV_FILE}" >/dev/null
    fi
}

echo ">>> 更新监控分支为: ${NEW_BRANCH}"
set_env_value "WATCH_BRANCH" "${NEW_BRANCH}"

if [[ -n "${NEW_TRIGGER}" ]]; then
    echo ">>> 更新触发模式为: ${NEW_TRIGGER}"
    set_env_value "TRIGGER_MODE" "${NEW_TRIGGER}"
fi

DOCKER_GID="$(stat -c '%g' /var/run/docker.sock)"
echo ">>> 重载 Jenkins 容器以同步更新 Webhook 过滤规则与 SCM 轮询分支..."
DOCKER_GID="${DOCKER_GID}" ${SUDO:+${SUDO} -E} docker compose \
    -p baosys-jenkins \
    --env-file "${ENV_FILE}" \
    -f "${INSTALL_DIR}/jenkins/docker-compose.jenkins.yml" \
    up -d --force-recreate

echo ">>> 完成！当前监控分支已切换为: ${NEW_BRANCH}（推送与轮询配置已同步更新）"
