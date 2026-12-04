#!/usr/bin/env bash
# 隔離測試資料庫；重現使用者 checksum 並驗證失敗時不會修改歷史。
set -euo pipefail
container_id="$1"
psql_cmd=(docker exec -i "$container_id" psql -X -v ON_ERROR_STOP=1 -U smartline_ops -d smartline_ops)
v11=backend/src/main/resources/db/migration/V11__pending_equipment_reports.sql
python3 - "$v11" <<'PY'
import pathlib, sys, zlib
s = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8-sig")
checksum = zlib.crc32("".join(s.splitlines()).encode("utf-8"))
assert checksum - 2**32 == -1932596972, checksum
PY
"${psql_cmd[@]}" <<'SQL'
CREATE TABLE equipment(id uuid PRIMARY KEY);
CREATE TABLE maintenance_incidents(id uuid PRIMARY KEY);
CREATE TABLE maintenance_activity(id uuid PRIMARY KEY);
CREATE TABLE flyway_schema_history(version varchar(50), success boolean, type varchar(20), script varchar(100), checksum int);
INSERT INTO flyway_schema_history VALUES ('11',true,'SQL','V11__pending_equipment_reports.sql',-1525832317);
INSERT INTO equipment VALUES ('00000000-0000-0000-0000-000000000001');
SQL
"${psql_cmd[@]}" < "$v11"
"${psql_cmd[@]}" <<'SQL'
INSERT INTO pending_equipment_reports(id,equipment_id,actor_user_id,actor_name,source_role,client_request_id,description,active_occurrence_ids,candidate_incident_ids,reported_at)
VALUES ('00000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-000000000003','test','OPERATOR','00000000-0000-0000-0000-000000000004','preserve-me','[]','[]',now());
SQL
repair() {
  python3 - "$v11" <<'PY' | "${psql_cmd[@]}"
import pathlib, sys
template = pathlib.Path("scripts/repair-v11-checksum.sql").read_text(encoding="utf-8")
print(template.replace("-- @CANONICAL_V11@", pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")))
PY
}
repair
repair
[[ "$("${psql_cmd[@]}" -Atc "SELECT checksum FROM flyway_schema_history WHERE version='11'")" == "-1932596972" ]]
[[ "$("${psql_cmd[@]}" -Atc "SELECT description FROM pending_equipment_reports")" == "preserve-me" ]]
[[ "$("${psql_cmd[@]}" -Atc "SELECT count(*) FROM pg_namespace WHERE nspname='smartline_v11_recovery_check'")" == "0" ]]
# 有結構漂移時必須拒絕，即使 checksum 是已知錯誤值。
"${psql_cmd[@]}" -c "UPDATE flyway_schema_history SET checksum=-1525832317; ALTER TABLE pending_equipment_reports ADD COLUMN unexpected text;"
if repair; then echo 'FAIL: schema drift accepted'; exit 1; fi
[[ "$("${psql_cmd[@]}" -Atc "SELECT checksum FROM flyway_schema_history WHERE version='11'")" == "-1525832317" ]]
"${psql_cmd[@]}" -c "ALTER TABLE pending_equipment_reports DROP COLUMN unexpected; UPDATE flyway_schema_history SET checksum=12345;"
if repair; then echo 'FAIL: unknown checksum accepted'; exit 1; fi
[[ "$("${psql_cmd[@]}" -Atc "SELECT checksum FROM flyway_schema_history WHERE version='11'")" == "12345" ]]
[[ "$("${psql_cmd[@]}" -Atc "SELECT description FROM pending_equipment_reports")" == "preserve-me" ]]
echo 'PASS: known V11 mismatch repaired; repeated run safe; schema drift and unknown checksum rejected; record preserved'
