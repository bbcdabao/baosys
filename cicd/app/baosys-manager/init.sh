#!/usr/bin/env bash
# ==============================================================================
# baosys-manager 子系统初始化钩子（仅当 STATE=on 时由 install-cicd.sh 自动 source 执行）
# 职责：生成初始管理员密码写回本模块 config-info.env；首次生成持久化 RSA-3072 JWT 私钥
# ==============================================================================

DEFAULT_ADMIN_USERNAME="${DEFAULT_ADMIN_USERNAME:-admin}"
ensure_secret "${APP_ENV_FILE}" "DEFAULT_ADMIN_PASSWORD" 16 "Bao" "!"

_jwt_key_file="${RUNTIME_DIR}/data/keys/signing-jwks.json"
if [[ -s "${_jwt_key_file}" ]]; then
    log "[baosys-manager] 检测到已有 JWT 签名密钥，复用: ${_jwt_key_file}"
else
    [[ -e "${_jwt_key_file}" ]] && ${SUDO} rm -f "${_jwt_key_file}"
    log "[baosys-manager] 首次生成持久化 JWT 签名私钥: ${_jwt_key_file}"
    ${SUDO} docker run --rm \
        -v "${RUNTIME_DIR}/data/keys:/keys" \
        -v "${APP_DIR}:/scripts:ro" \
        "${MAVEN_JDK_IMAGE:-maven:3.9-eclipse-temurin-25}" \
        java /scripts/GenerateSigningKey.java /keys/signing-jwks.json
    ${SUDO} chown 1000:1000 "${_jwt_key_file}"
    ${SUDO} chmod 640 "${_jwt_key_file}"
fi

MODULE_SUMMARY_NOTES+=("Manager 初始管理员|${DEFAULT_ADMIN_USERNAME} / ${DEFAULT_ADMIN_PASSWORD}")
