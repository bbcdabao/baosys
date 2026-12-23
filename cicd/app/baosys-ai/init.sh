#!/usr/bin/env bash
# ==============================================================================
# baosys-ai 子系统初始化钩子（仅当 STATE=on 时由 install-cicd.sh 自动 source 执行）
# 职责：首次自动生成 AI 加密主密钥与 Python 执行面内网通信令牌并写回本模块 config-info.env
# ==============================================================================

if [[ -z "${AI_CRYPTO_MASTER_KEY:-}" ]]; then
    AI_CRYPTO_MASTER_KEY="$(openssl rand -base64 32 2>/dev/null || head -c 32 /dev/urandom | base64 | tr -d '\n')"
    export AI_CRYPTO_MASTER_KEY
    set_env_value "${APP_ENV_FILE}" "AI_CRYPTO_MASTER_KEY" "${AI_CRYPTO_MASTER_KEY}"
    log "[baosys-ai] 已自动生成 AI 模型密钥加密主密钥 AI_CRYPTO_MASTER_KEY 并写入 ${APP_ENV_FILE}"
fi

ensure_secret "${APP_ENV_FILE}" "AI_RUNTIME_INTERNAL_TOKEN" 40
