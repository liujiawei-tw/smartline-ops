#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

ROOT="${SMARTLINEOPS_ROOT:-/opt/smartline-ops}"
COMPOSE_FILE="$ROOT/compose.prod.yaml"
BACKUP_DIR="$ROOT/backups"
KEEP_COUNT="${BACKUP_KEEP_COUNT:-7}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
ARCHIVE="$BACKUP_DIR/smartline-ops-$STAMP.tar.gz"
STAGE=""
TMP_ARCHIVE=""
QUIESCED=0

fail() {
    printf '備份失敗：%s\n' "$1" >&2
    exit 1
}

resume_services() {
    local failed=0
    docker compose -f "$COMPOSE_FILE" up -d --no-recreate --wait --wait-timeout 120 industrial >/dev/null || failed=1
    docker compose -f "$COMPOSE_FILE" up -d --no-recreate --wait --wait-timeout 120 backend >/dev/null || failed=1
    if (( failed == 0 )); then
        QUIESCED=0
    fi
    return "$failed"
}

cleanup() {
    local exit_code=$?
    trap - EXIT INT TERM
    if (( QUIESCED == 1 )); then
        if ! resume_services; then
            printf '%s\n' '警告：備份結束後有服務未能自動啟動。' >&2
            exit_code=1
        fi
    fi
    if [[ -n "$TMP_ARCHIVE" && -f "$TMP_ARCHIVE" ]]; then
        rm -- "$TMP_ARCHIVE"
    fi
    if [[ -n "$STAGE" && "$STAGE" == "$BACKUP_DIR"/.smartline-ops-stage.* && -d "$STAGE" ]]; then
        rm -rf -- "$STAGE"
    fi
    exit "$exit_code"
}

rotate_backups() {
    local -a discovered=() candidates=()
    local index file owner
    mapfile -t discovered < <(find "$BACKUP_DIR" -maxdepth 1 -type f -name 'smartline-ops-*.tar.gz' -printf '%T@ %p\n' | sort -nr | cut -d' ' -f2-)
    for file in "${discovered[@]}"; do
        owner="$(tar -xOzf "$file" archive-owner.txt 2>/dev/null || true)"
        if [[ "$owner" == 'created-by=smartline-ops-deployment-backup-v1' ]]; then
            candidates+=("$file")
        fi
    done
    for (( index = KEEP_COUNT; index < ${#candidates[@]}; index++ )); do
        file="${candidates[$index]}"
        rm -- "$file"
    done
}

trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

[[ -f "$COMPOSE_FILE" ]] || fail '找不到正式 Compose 檔案。'
[[ -f "$ROOT/.env" ]] || fail '找不到正式 .env，未執行備份。'
[[ "$KEEP_COUNT" =~ ^[1-9][0-9]*$ ]] || fail 'BACKUP_KEEP_COUNT 必須是正整數。'
for path in "$ROOT/data/knowledge" "$ROOT/data/fuxa"; do
    [[ -d "$path" && ! -L "$path" ]] || fail "找不到安全的持久資料目錄：${path#"$ROOT/"}。"
done
docker compose -f "$COMPOSE_FILE" ps --status running --services | grep -Fxq backend || fail 'backend 必須先處於 running 狀態。'
docker compose -f "$COMPOSE_FILE" ps --status running --services | grep -Fxq industrial || fail 'industrial 必須先處於 running 狀態。'

[[ ! -L "$BACKUP_DIR" ]] || fail '備份目錄不可為符號連結。'
mkdir -p -- "$BACKUP_DIR"
STAGE="$(mktemp -d "$BACKUP_DIR/.smartline-ops-stage.XXXXXX")"
[[ ! -e "$ARCHIVE" && ! -e "$ARCHIVE.tmp" ]] || fail '同一時間戳的備份檔已存在，為保護既有檔案已停止。'
TMP_ARCHIVE="$ARCHIVE.tmp"
printf '%s\n' 'created-by=smartline-ops-deployment-backup-v1' > "$STAGE/archive-owner.txt"
printf '%s\n' 'smartline-ops-backup-v1' > "$STAGE/archive-format.txt"
{
    printf 'created_at_utc=%s\n' "$STAMP"
    if git -C "$ROOT" rev-parse --verify HEAD >/dev/null 2>&1; then
        printf 'source_commit=%s\n' "$(git -C "$ROOT" rev-parse HEAD)"
    else
        printf '%s\n' 'source_commit=unavailable'
    fi
    printf '%s\n' 'consistency=backend_and_industrial_paused_during_snapshot'
} > "$STAGE/metadata.txt"

# 暫停可寫入文件與設備狀態的服務，讓資料庫與檔案目錄使用同一份靜止快照。
QUIESCED=1
docker compose -f "$COMPOSE_FILE" stop --timeout 30 backend industrial

docker compose -f "$COMPOSE_FILE" exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$STAGE/database.dump"
[[ -s "$STAGE/database.dump" ]] || fail 'pg_dump 沒有產生資料。'
cat > "$STAGE/database-counts.sql" <<'SQL'
SELECT table_name || '=' || row_count
FROM (
    SELECT 'production_lines' AS table_name, count(*)::bigint AS row_count FROM production_lines
    UNION ALL SELECT 'equipment', count(*)::bigint FROM equipment
    UNION ALL SELECT 'fault_codes', count(*)::bigint FROM fault_codes
    UNION ALL SELECT 'maintenance_incidents', count(*)::bigint FROM maintenance_incidents
    UNION ALL SELECT 'maintenance_records', count(*)::bigint FROM maintenance_records
    UNION ALL SELECT 'knowledge_documents', count(*)::bigint FROM knowledge_documents
    UNION ALL SELECT 'document_chunks', count(*)::bigint FROM document_chunks
) AS record_counts
ORDER BY table_name;
SQL
docker compose -f "$COMPOSE_FILE" exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At' \
    < "$STAGE/database-counts.sql" > "$STAGE/database-counts.txt"
tar --acls --xattrs --numeric-owner -czf "$STAGE/knowledge.tar.gz" -C "$ROOT" data/knowledge
tar --acls --xattrs --numeric-owner -czf "$STAGE/fuxa.tar.gz" -C "$ROOT" data/fuxa
sha256sum "$STAGE/archive-owner.txt" "$STAGE/archive-format.txt" "$STAGE/metadata.txt" "$STAGE/database.dump" "$STAGE/database-counts.txt" "$STAGE/knowledge.tar.gz" "$STAGE/fuxa.tar.gz" \
    | sed "s#  $STAGE/#  #" > "$STAGE/manifest.sha256"

tar -czf "$TMP_ARCHIVE" -C "$STAGE" archive-owner.txt archive-format.txt metadata.txt database.dump database-counts.txt knowledge.tar.gz fuxa.tar.gz manifest.sha256
chmod 600 -- "$TMP_ARCHIVE"
tar -tzf "$TMP_ARCHIVE" > "$STAGE/archive-list.txt"
grep -Fxq 'manifest.sha256' "$STAGE/archive-list.txt" || fail '備份封存檔缺少校驗清單。'
grep -Fxq 'archive-owner.txt' "$STAGE/archive-list.txt" || fail '備份封存檔缺少來源標記。'
mv -n -- "$TMP_ARCHIVE" "$ARCHIVE"
[[ ! -e "$TMP_ARCHIVE" ]] || fail '備份目標已出現，為保護既有檔案已停止。'
TMP_ARCHIVE=""
resume_services || fail '備份已完成，但 backend 或 industrial 未能啟動。'
rotate_backups
printf '備份完成：%s\n' "${ARCHIVE#"$ROOT/"}"
