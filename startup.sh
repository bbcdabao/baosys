#!/usr/bin/env bash
set -Eeuo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="$ROOT_DIR/out"
RUN_DIR="$ROOT_DIR/.run"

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
for name in "$@"; do
    if [[ "$name" != *.jar || "$name" == */* || "$name" == *\\* || ! -f "$OUT_DIR/$name" ]]; then
        echo "Expected an existing JAR filename in out: $name. Run mvn verify first." >&2
        exit 1
    fi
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
cleanup() {
    trap '' INT TERM
    if (( ${#pids[@]} > 0 )); then
        echo 'Stopping applications...'
        kill -TERM "${pids[@]}" 2>/dev/null || true
        # Give Spring shutdown hooks up to ten seconds, then force remaining JVMs to exit.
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
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

for jar in "${jars[@]}"; do
    echo "Starting ${jar##*/}"
    java -jar "$jar" &
    pids+=("$!")
done
echo 'Applications started. Press Ctrl+C to stop all applications.'
# Bash 4.3+: stop the group when any application exits, including startup failures.
wait -n
