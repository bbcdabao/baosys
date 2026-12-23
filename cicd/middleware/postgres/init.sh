#!/usr/bin/env bash
# ==============================================================================
# PostgreSQL 中间件初始化钩子（仅当 STATE=on 时由 install-cicd.sh 自动 source 执行）
# 职责：首次自动生成共享数据库密码 DB_PASSWORD 写回本模块 config-info.env，并登记摘要信息
# 注：端口是否对外暴露（EXPOSE_PORT=true|false）及端口冲突检测已由主脚本按 config-info.env 统一处理
# ==============================================================================

ensure_secret "${MW_ENV_FILE}" "DB_PASSWORD" 24

_pg_port_note="仅容器内网 ${DB_HOST:-baosys-postgres}:${DB_PORT:-5432} 可见"
if [[ "${EXPOSE_PORT:-false}" == "true" ]]; then
    _pg_port_note="已对外映射 ${POSTGRES_BIND_IP:-0.0.0.0}:${POSTGRES_HOST_PORT:-5432} -> 5432"
fi
MODULE_SUMMARY_NOTES+=("PostgreSQL 中间件|${DB_USERNAME:-baosys}@${DB_HOST:-baosys-postgres}:${DB_PORT:-5432}/${DB_NAME:-baosys_db} (${_pg_port_note})")
