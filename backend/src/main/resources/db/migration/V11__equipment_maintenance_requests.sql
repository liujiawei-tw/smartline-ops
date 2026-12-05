-- 設備層級報修先耐久保存，案件歧義由工程師核對；回報不代表已確認警報歸屬。
CREATE TABLE equipment_maintenance_requests (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    actor_user_id uuid REFERENCES app_users(id) ON DELETE SET NULL,
    actor_username_snapshot varchar(80) NOT NULL,
    client_request_id uuid NOT NULL,
    requested_incident_id uuid REFERENCES maintenance_incidents(id),
    incident_id uuid REFERENCES maintenance_incidents(id),
    activity_id uuid REFERENCES maintenance_activity(id),
    description text,
    occurrence_ids jsonb NOT NULL,
    candidate_ids jsonb NOT NULL,
    created_at timestamptz NOT NULL,
    assigned_at timestamptz,
    assigned_by uuid REFERENCES app_users(id) ON DELETE SET NULL,
    assignment_request_id uuid,
    version integer NOT NULL DEFAULT 0,
    UNIQUE (actor_user_id,client_request_id)
);
CREATE INDEX ix_equipment_maintenance_requests_pending
    ON equipment_maintenance_requests (equipment_id,created_at) WHERE incident_id IS NULL;
