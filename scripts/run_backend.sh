#!/usr/bin/env bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
cd "$PROJECT_DIR"

PYTHON="$PROJECT_DIR/.venv_faceswap/bin/python3"
if [ ! -f "$PYTHON" ]; then
    PYTHON="python3"
fi

echo "=========================================================="
echo " Starting ADhils Fitness AI & Personalization Backend"
BACKEND_HOST="${BACKEND_HOST:-127.0.0.1}"
BACKEND_PORT="${BACKEND_PORT:-8000}"
echo " Host: $BACKEND_HOST, Port: $BACKEND_PORT"
echo "=========================================================="

TLS_ARGS=()
if [ -n "${BACKEND_TLS_KEY:-}" ] && [ -n "${BACKEND_TLS_CERT:-}" ]; then
    TLS_ARGS=(--ssl-keyfile "$BACKEND_TLS_KEY" --ssl-certfile "$BACKEND_TLS_CERT")
fi

exec "$PYTHON" -m uvicorn backend.main:app --host "$BACKEND_HOST" --port "$BACKEND_PORT" "${TLS_ARGS[@]}"
