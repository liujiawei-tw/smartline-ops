-- 無維修案件的聊天控制也必須持久保存回執，與案件控制共用設備級交易鎖。
CREATE TABLE equipment_control_receipts (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    actor_user_id uuid REFERENCES app_users(id) ON DELETE SET NULL,
    actor_username_snapshot varchar(80) NOT NULL,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload)='object'),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX equipment_control_receipts_pending_idx ON equipment_control_receipts(equipment_id)
    WHERE payload->>'status'='PENDING';
