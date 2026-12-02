-- 舊對話不推測告警歸屬；新診斷以本次告警集合建立持久關聯。
ALTER TABLE chat_sessions ADD COLUMN diagnosis_key text;
CREATE UNIQUE INDEX idx_chat_sessions_owner_diagnosis
    ON chat_sessions(user_id, diagnosis_key) WHERE diagnosis_key IS NOT NULL;
