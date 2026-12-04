-- 設備層未歸屬回報，原始觀察與歸屬結果均保留；帳號 UUID 為歷史身分快照，刪帳號不抹去回報。
CREATE TABLE pending_equipment_reports (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    actor_user_id uuid NOT NULL,
    actor_name varchar(80) NOT NULL,
    source_role varchar(32) NOT NULL CHECK (source_role IN ('OPERATOR','ENGINEER','ADMIN')),
    client_request_id uuid NOT NULL,
    description text,
    active_occurrence_ids jsonb NOT NULL,
    candidate_incident_ids jsonb NOT NULL,
    reported_at timestamptz NOT NULL,
    resolved_incident_id uuid REFERENCES maintenance_incidents(id),
    resolved_activity_id uuid REFERENCES maintenance_activity(id),
    resolved_by uuid,
    resolved_at timestamptz,
    UNIQUE(actor_user_id,client_request_id),
    CHECK ((resolved_incident_id IS NULL AND resolved_activity_id IS NULL AND resolved_by IS NULL AND resolved_at IS NULL)
        OR (resolved_incident_id IS NOT NULL AND resolved_activity_id IS NOT NULL AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL))
);
CREATE INDEX ix_pending_equipment_reports_unresolved ON pending_equipment_reports(reported_at,id) WHERE resolved_incident_id IS NULL;
