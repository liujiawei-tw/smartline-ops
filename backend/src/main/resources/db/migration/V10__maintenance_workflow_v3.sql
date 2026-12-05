-- 將既有 VIEWER 帳號原地遷移為 OPERATOR，保留帳號 UUID、帳號名稱、密碼雜湊、啟用狀態與既有歷史關聯。
-- 先放寬稽核動作，再逐帳號記錄遷移；actor 為 NULL 代表系統遷移。
ALTER TABLE user_account_events DROP CONSTRAINT user_account_events_action_check;
ALTER TABLE user_account_events ADD CONSTRAINT user_account_events_action_check
    CHECK (action IN ('CREATE','UPDATE','RESET_PASSWORD','CHANGE_PASSWORD','BOOTSTRAP','DELETE','ROLE_MIGRATION'));

ALTER TABLE app_users DROP CONSTRAINT app_users_role_check;
WITH migrated AS (
    UPDATE app_users
       SET role='OPERATOR', auth_version=auth_version+1, updated_at=now()
     WHERE role='VIEWER'
     RETURNING id, enabled
)
INSERT INTO user_account_events(id,actor_user_id,target_user_id,action,previous_role,new_role,previous_enabled,new_enabled,created_at)
SELECT gen_random_uuid(),NULL,id,'ROLE_MIGRATION','VIEWER','OPERATOR',enabled,enabled,now()
  FROM migrated;

ALTER TABLE app_users ADD CONSTRAINT app_users_role_check
    CHECK (role IN ('OPERATOR','ENGINEER','ADMIN'));

ALTER TABLE maintenance_activity DROP CONSTRAINT maintenance_activity_kind_check;
ALTER TABLE maintenance_activity ADD CONSTRAINT maintenance_activity_kind_check
    CHECK (kind IN ('NOTE','CHECK_RESULT','AI_DIAGNOSIS','STATE_CHANGE','ALARM_LINK','RECORD_CONFIRMED',
                    'REPORT_REQUESTED','DELIVERY_VERIFIED','CONTROL_ACTION'));

-- A request ID is unique per authenticated actor across incidents, allowing safe retries before and after navigation.
CREATE UNIQUE INDEX uq_maintenance_report_request_actor_client
    ON maintenance_activity (actor_user_id, client_event_id)
    WHERE kind='REPORT_REQUESTED' AND actor_user_id IS NOT NULL AND client_event_id IS NOT NULL;

CREATE INDEX ix_maintenance_report_request_actor_time
    ON maintenance_activity (actor_user_id, occurred_at DESC, incident_id)
    WHERE kind='REPORT_REQUESTED' AND actor_user_id IS NOT NULL;

CREATE INDEX ix_maintenance_activity_delivery_latest
    ON maintenance_activity (incident_id, occurred_at DESC, id DESC)
    WHERE kind IN ('DELIVERY_VERIFIED','CONTROL_ACTION');
