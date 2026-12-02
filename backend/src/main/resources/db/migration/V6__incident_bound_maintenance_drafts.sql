ALTER TABLE maintenance_drafts
    ADD COLUMN incident_id uuid REFERENCES maintenance_incidents(id),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now();

UPDATE maintenance_drafts AS draft
   SET incident_id = incident.id
  FROM maintenance_incidents AS incident
 WHERE draft.payload ? 'incidentId'
   AND draft.payload->>'incidentId' = incident.id::text;

CREATE INDEX idx_maintenance_drafts_owner_incident_pending
    ON maintenance_drafts (user_id, incident_id, updated_at DESC)
    WHERE state = 'PENDING' AND incident_id IS NOT NULL;

CREATE INDEX idx_maintenance_drafts_session_pending
    ON maintenance_drafts (session_id, user_id, updated_at DESC)
    WHERE state = 'PENDING';
