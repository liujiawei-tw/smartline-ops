CREATE UNIQUE INDEX uq_fault_event_active_equipment_code
    ON fault_events (equipment_id, fault_code_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_fault_events_equipment_raised
    ON fault_events (equipment_id, raised_at DESC);

CREATE INDEX idx_fault_events_status_raised
    ON fault_events (status, raised_at DESC);

CREATE INDEX idx_equipment_telemetry_equipment_sampled
    ON equipment_telemetry (equipment_id, sampled_at DESC);

CREATE INDEX idx_incidents_equipment_opened
    ON maintenance_incidents (equipment_id, opened_at DESC);

CREATE INDEX idx_records_equipment_confirmed
    ON maintenance_records (equipment_id, confirmed_at DESC);

CREATE INDEX idx_records_incident_confirmed
    ON maintenance_records (incident_id, confirmed_at DESC);

CREATE INDEX idx_chat_sessions_owner_updated
    ON chat_sessions (user_id, updated_at DESC);

CREATE INDEX idx_chat_messages_session_created
    ON chat_messages (session_id, created_at);

CREATE INDEX idx_knowledge_documents_logical_status
    ON knowledge_documents (logical_document_id, status);

CREATE UNIQUE INDEX uq_knowledge_documents_current_ready
    ON knowledge_documents (logical_document_id)
    WHERE current_version = true AND status = 'READY';

CREATE INDEX idx_document_chunks_document
    ON document_chunks (document_id, chunk_no);

CREATE INDEX idx_event_receipts_received
    ON industrial_event_receipts (received_at);
