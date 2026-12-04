-- 僅限已知本機 V11 checksum 不一致；以 canonical V11 建立交易內比較表。
-- 禁止在正式端直接執行；必須先完成 pg_dump。任何異常均回滾。
BEGIN;
SET LOCAL lock_timeout = '10s';
SET LOCAL statement_timeout = '60s';
LOCK TABLE public.flyway_schema_history, public.pending_equipment_reports IN ACCESS EXCLUSIVE MODE;
DO $guard$
BEGIN
    IF (SELECT count(*) FROM public.flyway_schema_history WHERE version = '11') <> 1
       OR NOT EXISTS (
           SELECT 1 FROM public.flyway_schema_history
            WHERE version = '11' AND success AND type = 'SQL'
              AND script = 'V11__pending_equipment_reports.sql'
              AND checksum IN (-1525832317, -1932596972)
       ) THEN
        RAISE EXCEPTION 'V11 history is not the known recoverable version; no changes made';
    END IF;
END
$guard$;
-- 建立獨立 schema，若名稱已存在直接失敗；交易結束不留下比較資料表。
CREATE SCHEMA smartline_v11_recovery_check;
SET LOCAL search_path TO smartline_v11_recovery_check, public;
-- @CANONICAL_V11@
SET LOCAL search_path TO public, pg_catalog;

-- 比對資料表結構而非僅比對欄位名稱；不執行舊 SQL、不改正式資料表。
DO $verify$
DECLARE
    actual oid := 'public.pending_equipment_reports'::regclass;
    expected oid := 'smartline_v11_recovery_check.pending_equipment_reports'::regclass;
    a jsonb;
    e jsonb;
    relation_id oid;
    sig jsonb;
BEGIN
    FOREACH relation_id IN ARRAY ARRAY[actual, expected] LOOP
        SELECT jsonb_build_object(
          'relation', (SELECT jsonb_build_array(relkind, relpersistence, relrowsecurity, relforcerowsecurity, relispartition)
                        FROM pg_class WHERE oid = relation_id),
          'columns', (SELECT coalesce(jsonb_agg(jsonb_build_array(attname, format_type(atttypid, atttypmod),
                            attnotnull, attidentity, attgenerated, attcollation,
                            pg_get_expr(adbin, adrelid)) ORDER BY attnum), '[]'::jsonb)
                        FROM pg_attribute LEFT JOIN pg_attrdef ON adrelid = attrelid AND adnum = attnum
                       WHERE attrelid = relation_id AND attnum > 0 AND NOT attisdropped),
          'constraints', (SELECT coalesce(jsonb_agg(jsonb_build_array(conname, contype,
                              pg_get_constraintdef(oid, false), convalidated, condeferrable, condeferred)
                              ORDER BY conname), '[]'::jsonb)
                            FROM pg_constraint WHERE conrelid = relation_id),
          'indexes', (SELECT coalesce(jsonb_agg(jsonb_build_array(ic.relname, am.amname, i.indisunique, i.indisprimary,
                             i.indisexclusion, i.indimmediate, i.indisvalid, i.indisready, i.indislive,
                             i.indnullsnotdistinct, i.indnkeyatts, i.indnatts, i.indkey::text,
                             i.indclass::text, i.indcollation::text, i.indoption::text,
                             pg_get_expr(i.indexprs, i.indrelid), pg_get_expr(i.indpred, i.indrelid))
                             ORDER BY ic.relname), '[]'::jsonb)
                          FROM pg_index i JOIN pg_class ic ON ic.oid = i.indexrelid
                          JOIN pg_am am ON am.oid = ic.relam WHERE i.indrelid = relation_id),
          'custom_triggers', (SELECT count(*) FROM pg_trigger WHERE tgrelid = relation_id AND NOT tgisinternal),
          'policies', (SELECT count(*) FROM pg_policy WHERE polrelid = relation_id),
          'inheritance', (SELECT count(*) FROM pg_inherits WHERE inhrelid = relation_id OR inhparent = relation_id)
        ) INTO sig;
        IF relation_id = actual THEN a := sig; ELSE e := sig; END IF;
    END LOOP;
    IF a IS DISTINCT FROM e THEN
        RAISE EXCEPTION 'V11 schema differs from canonical migration; no changes made'
            USING DETAIL = (SELECT string_agg(key, ', ' ORDER BY key)
                              FROM jsonb_each(a) WHERE value IS DISTINCT FROM e -> key),
                  HINT = 'Inspect the original local migration and schema before creating an additive migration.';
    END IF;
    -- 僅更新已知 V11 checksum，不呼叫 Flyway repair、不修改其他歷史列。
    UPDATE public.flyway_schema_history SET checksum = -1932596972
     WHERE version = '11' AND success AND type = 'SQL'
       AND script = 'V11__pending_equipment_reports.sql' AND checksum = -1525832317;
    RAISE NOTICE 'V11 schema matches canonical migration; targeted checksum reconciliation complete';
END
$verify$;
DROP TABLE smartline_v11_recovery_check.pending_equipment_reports;
DROP SCHEMA smartline_v11_recovery_check;
COMMIT;
