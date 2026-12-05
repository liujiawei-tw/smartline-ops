ALTER TABLE maintenance_drafts
    ADD COLUMN is_current boolean NOT NULL DEFAULT false,
    ADD COLUMN result_acknowledged boolean NOT NULL DEFAULT false,
    ADD COLUMN cause_acknowledged boolean NOT NULL DEFAULT false;

WITH ranked AS (
    SELECT d.id,
           row_number() OVER (
               PARTITION BY d.user_id, d.incident_id
               ORDER BY (d.record_id IS NOT NULL) DESC, d.updated_at DESC NULLS LAST, d.id DESC
           ) AS rank_in_owner_incident,
           d.record_id,
           d.expires_at,
           i.status AS incident_status
      FROM maintenance_drafts d
      JOIN maintenance_incidents i ON i.id = d.incident_id
     WHERE d.state = 'PENDING' AND d.incident_id IS NOT NULL
       AND (d.record_id IS NOT NULL OR (d.expires_at > now() AND i.status <> 'CLOSED'))
)
UPDATE maintenance_drafts d
   SET is_current = true
  FROM ranked r
 WHERE r.id = d.id
   AND r.rank_in_owner_incident = 1
   AND (r.record_id IS NOT NULL OR (r.expires_at > now() AND r.incident_status <> 'CLOSED'));

DROP INDEX IF EXISTS uq_workspace_draft_owner_incident_pending;

CREATE UNIQUE INDEX uq_maintenance_draft_owner_incident_current
    ON maintenance_drafts (user_id, incident_id)
    WHERE state = 'PENDING' AND is_current AND incident_id IS NOT NULL;

CREATE INDEX idx_maintenance_activity_incident_latest
    ON maintenance_activity (incident_id, occurred_at DESC, id DESC);
