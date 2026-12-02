#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

ROOT="${SMARTLINEOPS_ROOT:-/opt/smartline-ops}"
COMPOSE_FILE="$ROOT/compose.prod.yaml"
ARCHIVE_INPUT="${1:-}"
STAGE=""
CONTAINER_NAME="smartline-restore-verify-${BASHPID:-$$}-${RANDOM}-${RANDOM}"
CONTAINER_CREATED=0

fail() {
    printf '隔離還原驗證失敗：%s\n' "$1" >&2
    exit 1
}

validate_archive_types() {
    local archive="$1"
    local listing="$2"
    local entry kind
    tar -tvzf "$archive" > "$listing" || return 1
    while IFS= read -r entry; do
        kind="${entry:0:1}"
        [[ "$kind" == '-' || "$kind" == 'd' ]] || return 1
    done < "$listing"
}

cleanup() {
    local exit_code=$?
    trap - EXIT INT TERM
    if (( CONTAINER_CREATED == 1 )); then
        docker rm -f "$CONTAINER_NAME" >/dev/null 2>&1 || exit_code=1
    fi
    if [[ -n "$STAGE" && "$STAGE" == "${TMPDIR:-/tmp}"/smartline-ops-restore-verify.* && -d "$STAGE" ]]; then
        rm -rf -- "$STAGE"
    fi
    exit "$exit_code"
}

trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

[[ -n "$ARCHIVE_INPUT" ]] || fail '請提供備份封存檔路徑。'
[[ -f "$ARCHIVE_INPUT" ]] || fail '找不到指定的備份封存檔。'
[[ -f "$COMPOSE_FILE" && -f "$ROOT/.env" ]] || fail '找不到正式 Compose 或 .env，未啟動隔離資料庫。'
command -v docker >/dev/null 2>&1 || fail '找不到 Docker CLI。'
command -v sha256sum >/dev/null 2>&1 || fail '找不到 sha256sum。'
command -v openssl >/dev/null 2>&1 || fail '找不到 openssl。'

ARCHIVE="$(realpath -- "$ARCHIVE_INPUT")"
STAGE="$(mktemp -d "${TMPDIR:-/tmp}/smartline-ops-restore-verify.XXXXXX")"
EXPECTED_LIST="$STAGE/expected-files.txt"
ACTUAL_LIST="$STAGE/archive-files.txt"
cat > "$EXPECTED_LIST" <<'EOF'
archive-format.txt
archive-owner.txt
database.dump
database-counts.txt
fuxa.tar.gz
knowledge.tar.gz
manifest.sha256
metadata.txt
EOF
tar -tzf "$ARCHIVE" | LC_ALL=C sort > "$ACTUAL_LIST" || fail '備份封存檔無法讀取。'
LC_ALL=C sort -o "$EXPECTED_LIST" "$EXPECTED_LIST"
diff -u "$EXPECTED_LIST" "$ACTUAL_LIST" >/dev/null || fail '備份封存檔內容與預期格式不符。'
validate_archive_types "$ARCHIVE" "$STAGE/archive-types.txt" || fail '備份封存檔含有非一般檔案或目錄。'
tar -xzf "$ARCHIVE" -C "$STAGE"
[[ "$(cat "$STAGE/archive-owner.txt")" == 'created-by=smartline-ops-deployment-backup-v1' ]] || fail '備份來源標記不符。'
[[ "$(cat "$STAGE/archive-format.txt")" == 'smartline-ops-backup-v1' ]] || fail '備份格式版本不支援。'
(cd "$STAGE" && sha256sum -c manifest.sha256 >/dev/null) || fail '備份 SHA256 驗證失敗。'
[[ -s "$STAGE/database.dump" ]] || fail '備份中沒有資料庫封存內容。'
[[ -s "$STAGE/database-counts.txt" ]] || fail '備份中沒有資料表筆數清單。'

for item in knowledge fuxa; do
    archive_file="$STAGE/$item.tar.gz"
    listing_file="$STAGE/$item-files.txt"
    tar -tzf "$archive_file" > "$listing_file" || fail '文件封存檔無法讀取。'
    while IFS= read -r member; do
        case "$member" in
            /*|../*|*/../*|*/..) fail '文件封存檔含有不安全路徑。' ;;
        esac
        case "$item:$member" in
            knowledge:data/knowledge|knowledge:data/knowledge/*|fuxa:data/fuxa|fuxa:data/fuxa/*) ;;
            *) fail '文件封存檔路徑與預期不符。' ;;
        esac
    done < "$listing_file"
    validate_archive_types "$archive_file" "$STAGE/$item-types.txt" || fail '文件封存檔含有連結或特殊檔案。'
done
mkdir -p "$STAGE/restored-files"
tar -xzf "$STAGE/knowledge.tar.gz" -C "$STAGE/restored-files"
tar -xzf "$STAGE/fuxa.tar.gz" -C "$STAGE/restored-files"
[[ -d "$STAGE/restored-files/data/knowledge" && -d "$STAGE/restored-files/data/fuxa" ]] || fail '隔離文件解壓後缺少預期目錄。'

DB_IMAGE="$(docker compose --env-file "$ROOT/.env" -f "$COMPOSE_FILE" config --images | awk '/^pgvector\/pgvector:/ { print; exit }')"
[[ -n "$DB_IMAGE" ]] || fail '無法從正式 Compose 取得 PostgreSQL 映像名稱。'
docker container inspect "$CONTAINER_NAME" >/dev/null 2>&1 && fail '隔離容器名稱已被使用，未變更既有容器。'
RESTORE_PASSWORD="$(openssl rand -hex 32)"
docker create \
    --name "$CONTAINER_NAME" \
    --network none \
    --env POSTGRES_DB=smartline_restore_verify \
    --env POSTGRES_USER=smartline_restore_verify \
    --env "POSTGRES_PASSWORD=$RESTORE_PASSWORD" \
    "$DB_IMAGE" >/dev/null
CONTAINER_CREATED=1
docker start "$CONTAINER_NAME" >/dev/null

ready=0
for attempt in {1..60}; do
    if docker exec "$CONTAINER_NAME" pg_isready -U smartline_restore_verify -d smartline_restore_verify >/dev/null 2>&1; then
        ready=1
        break
    fi
    sleep 1
done
(( ready == 1 )) || fail '隔離 PostgreSQL 未能在期限內啟動。'
docker exec -i "$CONTAINER_NAME" pg_restore --list < "$STAGE/database.dump" >/dev/null 2>&1 || fail '資料庫封存內容無法解析。'
docker exec -i "$CONTAINER_NAME" pg_restore \
    --exit-on-error --no-owner --no-acl \
    -U smartline_restore_verify -d smartline_restore_verify \
    < "$STAGE/database.dump" >/dev/null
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
docker exec -i "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -At \
    -U smartline_restore_verify -d smartline_restore_verify \
    < "$STAGE/database-counts.sql" > "$STAGE/database-counts.actual.txt"
diff -u "$STAGE/database-counts.txt" "$STAGE/database-counts.actual.txt" >/dev/null || fail '隔離還原後關鍵資料表筆數與備份紀錄不符。'
TABLE_COUNT="$(wc -l < "$STAGE/database-counts.actual.txt" | tr -d '[:space:]')"

printf '隔離還原驗證完成：資料表 %s；knowledge 與 FUXA 目錄已驗證；未連線正式資料庫。\n' "$TABLE_COUNT"
