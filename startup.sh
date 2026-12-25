#!/usr/bin/env bash
set -Eeuo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="$ROOT_DIR/out"
RUN_DIR="$ROOT_DIR/.run"

read_dotenv_value() {
    local file="$1"
    local key="$2"
    [[ -f "$file" ]] || return 0
    local line val
    while IFS= read -r line || [[ -n "$line" ]]; do
        line="${line#"${line%%[![:space:]]*}"}"
        [[ -z "$line" || "$line" == \#* ]] && continue
        if [[ "$line" == "${key}="* ]]; then
            val="${line#"${key}="}"
            val="${val%$'\r'}"
            val="${val#\"}"
            val="${val%\"}"
            val="${val#\'}"
            val="${val%\'}"
            printf '%s' "$val"
            return 0
        fi
    done < "$file"
}

check_http_health() {
    local url="$1"
    if command -v curl >/dev/null 2>&1; then
        curl -fsS --max-time 2 "$url" >/dev/null 2>&1
        return $?
    fi
    return 1
}

if (( $# == 0 )); then
    if [[ ! -d "$OUT_DIR" ]]; then
        echo 'Directory out does not exist. Run mvn verify first.' >&2
        exit 1
    fi
    shopt -s nullglob
    manager_svc=()
    other_svcs=()
    manager_web=()
    other_webs=()
    for path in "$OUT_DIR"/*.jar; do
        [[ -f "$path" ]] || continue
        name="${path##*/}"
        [[ "$name" == *-sources.jar || "$name" == *-javadoc.jar ]] && continue
        if [[ "$name" == 'baosys-manager.jar' ]]; then
            manager_svc+=("$name")
        elif [[ "$name" == 'baosys-manager-web.jar' ]]; then
            manager_web+=("$name")
        elif [[ "$name" == *-web.jar ]]; then
            other_webs+=("$name")
        else
            other_svcs+=("$name")
        fi
    done
    shopt -u nullglob
    set -- "${manager_svc[@]}" "${other_svcs[@]}" "${manager_web[@]}" "${other_webs[@]}"
    if (( $# == 0 )); then
        echo 'No runnable JAR files found in out. Run mvn verify first.' >&2
        exit 1
    fi
fi
jars=()
has_ai_service=false
for name in "$@"; do
    if [[ "$name" != *.jar || "$name" == */* || "$name" == *\\* || ! -f "$OUT_DIR/$name" ]]; then
        echo "Expected an existing JAR filename in out: $name. Run mvn verify first." >&2
        exit 1
    fi
    [[ "$name" == 'baosys-ai.jar' ]] && has_ai_service=true
    jars+=("$OUT_DIR/$name")
done
command -v java >/dev/null || { echo 'java is required on PATH.' >&2; exit 1; }
mkdir -p -- "$RUN_DIR"
cd -- "$RUN_DIR"

if [[ -z "${JWT_JWK_SET_LOCATION:-}" ]]; then
    if [[ -f "$OUT_DIR/signing-jwks.json" ]]; then
        if [[ ! -e signing-jwks.json ]]; then
            cp -p -n -- "$OUT_DIR/signing-jwks.json" signing-jwks.json
        fi
        if ! cmp -s -- "$OUT_DIR/signing-jwks.json" signing-jwks.json; then
            echo 'Signing keys in out and .run differ. Select the intended key with JWT_JWK_SET_LOCATION.' >&2
            exit 1
        fi
    fi
    if [[ ! -e signing-jwks.json ]]; then
        java "$ROOT_DIR/scripts/GenerateSigningKey.java" signing-jwks.json
    fi
    [[ -f signing-jwks.json && -s signing-jwks.json ]] || { echo 'Signing key file is missing or empty.' >&2; exit 1; }
    export JWT_JWK_SET_LOCATION='file:./signing-jwks.json'
fi

export DEFAULT_ADMIN_ENABLED="${DEFAULT_ADMIN_ENABLED:-true}"
export DEFAULT_ADMIN_USERNAME="${DEFAULT_ADMIN_USERNAME:-admin}"
export DEFAULT_ADMIN_PASSWORD="${DEFAULT_ADMIN_PASSWORD:-LocalAdmin123!}"

pids=()
started_runtime_compose=false
runtime_compose_file=""

cleanup() {
    trap '' INT TERM
    if (( ${#pids[@]} > 0 )); then
        echo 'Stopping applications...'
        kill -TERM "${pids[@]}" 2>/dev/null || true
        # Give shutdown hooks up to ten seconds, then force remaining processes to exit.
        for ((attempt = 0; attempt < 10; attempt++)); do
            alive=false
            for pid in "${pids[@]}"; do
                if kill -0 "$pid" 2>/dev/null; then alive=true; break; fi
            done
            if [[ "$alive" == false ]]; then break; fi
            sleep 1
        done
        kill -KILL "${pids[@]}" 2>/dev/null || true
        wait "${pids[@]}" 2>/dev/null || true
    fi
    if [[ "$started_runtime_compose" == true && -n "$runtime_compose_file" ]]; then
        echo 'Stopping baosys-ai-runtime container...'
        docker compose -f "$runtime_compose_file" stop >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

AI_RUNTIME_DIR="$ROOT_DIR/baosys-ai-runtime"
if [[ "$has_ai_service" == true && -d "$AI_RUNTIME_DIR" ]]; then
    export AI_RUNTIME_PORT="${AI_RUNTIME_PORT:-5050}"
    export AI_RUNTIME_BASE_URL="${AI_RUNTIME_BASE_URL:-http://127.0.0.1:${AI_RUNTIME_PORT}}"
    runtime_host_port="${AI_RUNTIME_BASE_URL#*://}"
    runtime_host_port="${runtime_host_port%%/*}"
    runtime_host="${runtime_host_port%%:*}"
    if [[ "$runtime_host_port" == *:* ]]; then
        export AI_RUNTIME_PORT="${runtime_host_port##*:}"
    fi
    if [[ -z "${AI_RUNTIME_INTERNAL_TOKEN:-}" ]]; then
        dotenv_token="$(read_dotenv_value "$AI_RUNTIME_DIR/.env" 'AI_RUNTIME_INTERNAL_TOKEN')"
        export AI_RUNTIME_INTERNAL_TOKEN="${dotenv_token:-baosys-local-dev-runtime-token}"
    fi

    health_url="${AI_RUNTIME_BASE_URL%/}/health"
    if check_http_health "$health_url"; then
        echo "Reusing running baosys-ai-runtime at $AI_RUNTIME_BASE_URL"
    elif [[ "$runtime_host" != "127.0.0.1" && "$runtime_host" != "localhost" ]]; then
        echo "Warning: baosys-ai-runtime points to remote host $AI_RUNTIME_BASE_URL and is not reachable; skipping local auto-start." >&2
    elif [[ -x "$AI_RUNTIME_DIR/.venv/bin/python" ]]; then
        echo "Starting baosys-ai-runtime (.venv :${AI_RUNTIME_PORT})"
        (
            cd -- "$AI_RUNTIME_DIR"
            AI_RUNTIME_JAVA_CALLBACK_URL="${AI_RUNTIME_JAVA_CALLBACK_URL:-http://127.0.0.1:9092/baosys-ai}" \
            AI_RUNTIME_ALLOW_INSECURE_DEV="${AI_RUNTIME_ALLOW_INSECURE_DEV:-true}" \
            exec "$AI_RUNTIME_DIR/.venv/bin/python" -m uvicorn app.main:app --host 127.0.0.1 --port "$AI_RUNTIME_PORT"
        ) &
        pids+=("$!")
    elif command -v uv >/dev/null 2>&1; then
        echo "Starting baosys-ai-runtime (uv :${AI_RUNTIME_PORT})"
        (
            cd -- "$AI_RUNTIME_DIR"
            AI_RUNTIME_JAVA_CALLBACK_URL="${AI_RUNTIME_JAVA_CALLBACK_URL:-http://127.0.0.1:9092/baosys-ai}" \
            AI_RUNTIME_ALLOW_INSECURE_DEV="${AI_RUNTIME_ALLOW_INSECURE_DEV:-true}" \
            exec uv run uvicorn app.main:app --host 127.0.0.1 --port "$AI_RUNTIME_PORT"
        ) &
        pids+=("$!")
    elif command -v docker >/dev/null 2>&1 && [[ -f "$AI_RUNTIME_DIR/docker-compose.local.yml" ]] && docker info >/dev/null 2>&1; then
        echo "Starting baosys-ai-runtime (docker compose :${AI_RUNTIME_PORT})"
        docker compose -f "$AI_RUNTIME_DIR/docker-compose.local.yml" up -d
        runtime_compose_file="$AI_RUNTIME_DIR/docker-compose.local.yml"
        started_runtime_compose=true
    else
        echo 'Warning: baosys-ai-runtime was not started automatically (neither .venv, uv, nor Docker is available). Start it manually before using AI chat/RAG/workflows.' >&2
    fi
fi

for jar in "${jars[@]}"; do
    echo "Starting ${jar##*/}"
    java -jar "$jar" &
    pids+=("$!")
done
echo 'Applications started. Press Ctrl+C to stop all applications.'
# Bash 4.3+: stop the group when any application exits, including startup failures.
wait -n
