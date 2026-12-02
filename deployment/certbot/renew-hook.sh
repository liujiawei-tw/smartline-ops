#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="${SMARTLINEOPS_ROOT:-/opt/smartline-ops}"
COMPOSE_FILE="$ROOT/compose.prod.yaml"

if [[ ! -f "$COMPOSE_FILE" ]]; then
    printf '%s\n' '找不到正式 Compose 檔案，無法重新載入 Nginx。' >&2
    exit 1
fi

cd "$ROOT"
docker compose -f "$COMPOSE_FILE" exec -T web nginx -t
docker compose -f "$COMPOSE_FILE" exec -T web nginx -s reload
