-- 永久刪除登入帳號時保留歷史身分及資料關聯，不保存密碼雜湊。
CREATE TABLE deleted_user_accounts (
    id uuid PRIMARY KEY,
    username varchar(80) NOT NULL,
    role varchar(32) NOT NULL,
    deleted_by uuid NOT NULL,
    deleted_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE deleted_user_references (
    deleted_user_id uuid NOT NULL REFERENCES deleted_user_accounts(id),
    table_name varchar(64) NOT NULL,
    column_name varchar(64) NOT NULL,
    row_id uuid NOT NULL,
    PRIMARY KEY (deleted_user_id, table_name, column_name, row_id)
);
ALTER TABLE maintenance_activity ADD COLUMN actor_username_snapshot varchar(80);
UPDATE maintenance_activity a SET actor_username_snapshot=u.username FROM app_users u WHERE u.id=a.actor_user_id;

-- 稽核保留原 UUID；刪除後仍可由身分快照追溯。
ALTER TABLE user_account_events DROP CONSTRAINT user_account_events_actor_user_id_fkey;
ALTER TABLE user_account_events DROP CONSTRAINT user_account_events_target_user_id_fkey;
ALTER TABLE user_account_events DROP CONSTRAINT user_account_events_action_check;
ALTER TABLE user_account_events ADD CONSTRAINT user_account_events_action_check
    CHECK (action IN ('CREATE','UPDATE','RESET_PASSWORD','CHANGE_PASSWORD','BOOTSTRAP','DELETE'));

DO $$
DECLARE relation record;
BEGIN
    FOR relation IN
        SELECT con.conname, tbl.relname AS table_name, att.attname AS column_name
        FROM pg_constraint con
        JOIN pg_class tbl ON tbl.oid=con.conrelid
        JOIN pg_attribute att ON att.attrelid=con.conrelid AND att.attnum=con.conkey[1]
        WHERE con.contype='f' AND con.confrelid='app_users'::regclass
    LOOP
        EXECUTE format('ALTER TABLE %I ALTER COLUMN %I DROP NOT NULL', relation.table_name, relation.column_name);
        EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', relation.table_name, relation.conname);
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (%I) REFERENCES app_users(id) ON DELETE SET NULL',
            relation.table_name, relation.conname, relation.column_name);
    END LOOP;
END $$;
