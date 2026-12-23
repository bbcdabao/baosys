#!/usr/bin/env bash
# ==============================================================================
# Redis 中间件初始化钩子（仅当 STATE=on 时由 install-cicd.sh 自动 source 执行）
# 职责：首次自动生成 REDIS_PASSWORD 写回本模块 config-info.env，并登记摘要信息
# ==============================================================================

ensure_secret "${MW_ENV_FILE}" "REDIS_PASSWORD" 24

_redis_port_note="仅容器内网 baosys-redis:6379 可见"
if [[ "${EXPOSE_PORT:-false}" == "true" ]]; then
    _redis_port_note="已对外映射 ${REDIS_BIND_IP:-0.0.0.0}:${REDIS_HOST_PORT:-6379} -> 6379"
fi
MODULE_SUMMARY_NOTES+=("Redis 中间件|baosys-redis:6379 / 密码: ${REDIS_PASSWORD} (${_redis_port_note})")
