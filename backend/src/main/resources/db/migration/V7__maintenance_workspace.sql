ALTER TABLE maintenance_incidents
    ADD COLUMN started_at timestamptz;

ALTER TABLE maintenance_drafts
    ADD COLUMN origin varchar(16) NOT NULL DEFAULT 'CHAT'
        CHECK (origin IN ('CHAT', 'WORKSPACE'));

CREATE UNIQUE INDEX uq_workspace_draft_owner_incident_pending
    ON maintenance_drafts (user_id, incident_id)
    WHERE origin = 'WORKSPACE' AND state = 'PENDING' AND incident_id IS NOT NULL;

CREATE TABLE maintenance_activity (
    id uuid PRIMARY KEY,
    incident_id uuid NOT NULL REFERENCES maintenance_incidents(id),
    actor_user_id uuid REFERENCES app_users(id),
    kind varchar(24) NOT NULL CHECK (kind IN ('NOTE', 'CHECK_RESULT', 'AI_DIAGNOSIS', 'STATE_CHANGE', 'ALARM_LINK', 'RECORD_CONFIRMED')),
    message_id uuid REFERENCES chat_messages(id),
    client_event_id uuid,
    occurred_at timestamptz NOT NULL,
    payload jsonb NOT NULL,
    synthetic boolean NOT NULL DEFAULT false,
    CHECK (jsonb_typeof(payload) = 'object')
);

CREATE UNIQUE INDEX uq_maintenance_activity_client_event
    ON maintenance_activity (incident_id, client_event_id)
    WHERE client_event_id IS NOT NULL;

CREATE INDEX idx_maintenance_activity_incident_time
    ON maintenance_activity (incident_id, occurred_at, id);
