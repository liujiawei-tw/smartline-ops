CREATE TABLE industrial_run_registry (
    run_id uuid PRIMARY KEY,
    started_at timestamptz,
    registered_at timestamptz NOT NULL DEFAULT now()
);

-- 舊版只保存目前 run 與已收事件；先登記可還原的 UUID，避免升級後重用。
INSERT INTO industrial_run_registry(run_id)
SELECT run_id FROM industrial_event_receipts
UNION
SELECT current_run_id FROM industrial_run_state WHERE current_run_id IS NOT NULL
UNION
SELECT run_id FROM equipment_status WHERE run_id IS NOT NULL
UNION
SELECT run_id FROM equipment_telemetry
ON CONFLICT (run_id) DO NOTHING;

ALTER TABLE industrial_run_state
    ADD CONSTRAINT fk_industrial_run_state_registry
    FOREIGN KEY (current_run_id) REFERENCES industrial_run_registry(run_id);

ALTER TABLE industrial_event_receipts
    ADD CONSTRAINT fk_industrial_event_receipts_registry
    FOREIGN KEY (run_id) REFERENCES industrial_run_registry(run_id);
