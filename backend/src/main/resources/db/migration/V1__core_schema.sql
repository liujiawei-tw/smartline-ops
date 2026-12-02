CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE app_users (
    id uuid PRIMARY KEY,
    username varchar(80) NOT NULL UNIQUE,
    password_hash varchar(255) NOT NULL,
    role varchar(16) NOT NULL CHECK (role IN ('VIEWER', 'ENGINEER', 'ADMIN')),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE production_lines (
    id uuid PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    name varchar(160) NOT NULL,
    description text,
    sort_order integer NOT NULL DEFAULT 0
);

CREATE TABLE equipment_models (
    id uuid PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    type varchar(32) NOT NULL CHECK (type IN ('CONVEYOR', 'ROBOT', 'VISION')),
    synthetic boolean NOT NULL DEFAULT true,
    specs jsonb NOT NULL DEFAULT '{}'::jsonb
);

CREATE TABLE equipment (
    id uuid PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    line_id uuid NOT NULL REFERENCES production_lines(id),
    model_id uuid NOT NULL REFERENCES equipment_models(id),
    name varchar(160) NOT NULL,
    position integer NOT NULL DEFAULT 0,
    upstream_equipment_id uuid REFERENCES equipment(id),
    synthetic boolean NOT NULL DEFAULT true,
    CHECK (upstream_equipment_id IS NULL OR upstream_equipment_id <> id)
);

CREATE TABLE fault_codes (
    id uuid PRIMARY KEY,
    model_id uuid NOT NULL REFERENCES equipment_models(id),
    code varchar(64) NOT NULL,
    title varchar(200) NOT NULL,
    severity varchar(16) NOT NULL CHECK (severity IN ('WARNING', 'FAULT')),
    description text NOT NULL,
    synthetic boolean NOT NULL DEFAULT true,
    UNIQUE (model_id, code),
    UNIQUE (model_id, id)
);

CREATE TABLE equipment_status (
    equipment_id uuid PRIMARY KEY REFERENCES equipment(id),
    operating_state varchar(16) NOT NULL CHECK (operating_state IN ('RUNNING', 'IDLE', 'STOPPED', 'MAINTENANCE', 'OFFLINE')),
    alarm_level varchar(16) NOT NULL CHECK (alarm_level IN ('NONE', 'WARNING', 'FAULT')),
    metrics jsonb NOT NULL DEFAULT '{}'::jsonb,
    observed_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL,
    run_id uuid,
    sequence bigint NOT NULL DEFAULT 0 CHECK (sequence >= 0)
);

CREATE TABLE equipment_telemetry (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    sampled_at timestamptz NOT NULL,
    metrics jsonb NOT NULL,
    run_id uuid NOT NULL,
    UNIQUE (equipment_id, sampled_at)
);

CREATE TABLE maintenance_incidents (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    incident_no varchar(64) NOT NULL UNIQUE,
    status varchar(16) NOT NULL CHECK (status IN ('OPEN', 'DIAGNOSING', 'IN_REPAIR', 'RESOLVED', 'CLOSED')),
    opened_at timestamptz NOT NULL,
    resolved_at timestamptz,
    closed_at timestamptz,
    confirmed_cause text,
    cause_status varchar(16) NOT NULL CHECK (cause_status IN ('CONFIRMED', 'UNCONFIRMED')),
    assigned_user_id uuid REFERENCES app_users(id),
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK (resolved_at IS NULL OR resolved_at >= opened_at),
    CHECK (closed_at IS NULL OR resolved_at IS NULL OR closed_at >= resolved_at),
    CHECK (cause_status <> 'CONFIRMED' OR confirmed_cause IS NOT NULL)
);

CREATE TABLE fault_events (
    id uuid PRIMARY KEY,
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    fault_code_id uuid NOT NULL REFERENCES fault_codes(id),
    occurrence_id uuid NOT NULL UNIQUE,
    incident_id uuid REFERENCES maintenance_incidents(id),
    raised_at timestamptz NOT NULL,
    cleared_at timestamptz,
    acknowledged_at timestamptz,
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'CLEARED')),
    evidence jsonb NOT NULL DEFAULT '{}'::jsonb,
    synthetic boolean NOT NULL DEFAULT true,
    CHECK ((status = 'ACTIVE' AND cleared_at IS NULL) OR (status = 'CLEARED' AND cleared_at IS NOT NULL)),
    CHECK (cleared_at IS NULL OR cleared_at >= raised_at),
    CHECK (acknowledged_at IS NULL OR acknowledged_at >= raised_at)
);

CREATE TABLE maintenance_records (
    id uuid PRIMARY KEY,
    record_no varchar(64) NOT NULL UNIQUE,
    incident_id uuid NOT NULL REFERENCES maintenance_incidents(id),
    equipment_id uuid NOT NULL REFERENCES equipment(id),
    cause_status varchar(16) NOT NULL CHECK (cause_status IN ('CONFIRMED', 'UNCONFIRMED')),
    confirmed_cause text,
    action_taken text NOT NULL,
    result varchar(16) NOT NULL CHECK (result IN ('RESOLVED', 'PARTIAL', 'FAILED', 'UNKNOWN')),
    started_at timestamptz,
    finished_at timestamptz,
    downtime_minutes integer CHECK (downtime_minutes IS NULL OR downtime_minutes >= 0),
    created_by uuid NOT NULL REFERENCES app_users(id),
    confirmed_at timestamptz NOT NULL,
    source varchar(16) NOT NULL CHECK (source IN ('INPUT_FORM', 'CHAT', 'SEED')),
    idempotency_key varchar(128),
    synthetic boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (finished_at IS NULL OR started_at IS NULL OR finished_at >= started_at),
    CHECK (cause_status <> 'CONFIRMED' OR confirmed_cause IS NOT NULL),
    UNIQUE (created_by, idempotency_key)
);

CREATE TABLE incident_fault_events (
    incident_id uuid NOT NULL REFERENCES maintenance_incidents(id),
    fault_event_id uuid NOT NULL REFERENCES fault_events(id),
    linked_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (incident_id, fault_event_id)
);

CREATE TABLE maintenance_record_fault_events (
    maintenance_record_id uuid NOT NULL REFERENCES maintenance_records(id),
    fault_event_id uuid NOT NULL REFERENCES fault_events(id),
    PRIMARY KEY (maintenance_record_id, fault_event_id)
);

CREATE TABLE chat_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_users(id),
    equipment_id uuid REFERENCES equipment(id),
    incident_id uuid REFERENCES maintenance_incidents(id),
    title varchar(240) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE chat_messages (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES chat_sessions(id),
    role varchar(16) NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    content text NOT NULL,
    structured_result jsonb,
    source_refs jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE maintenance_drafts (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_users(id),
    session_id uuid REFERENCES chat_sessions(id),
    payload jsonb NOT NULL,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0),
    state varchar(16) NOT NULL CHECK (state IN ('PENDING', 'CONFIRMED', 'EXPIRED', 'CANCELLED')),
    expires_at timestamptz NOT NULL,
    confirmation_hash varchar(128),
    record_id uuid REFERENCES maintenance_records(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((state <> 'CONFIRMED') OR record_id IS NOT NULL)
);

CREATE TABLE diagnosis_feedback (
    id uuid PRIMARY KEY,
    message_id uuid REFERENCES chat_messages(id),
    maintenance_record_id uuid REFERENCES maintenance_records(id),
    incident_id uuid REFERENCES maintenance_incidents(id),
    helpful boolean,
    comment text,
    submitted_by uuid NOT NULL REFERENCES app_users(id),
    confirmed_at timestamptz NOT NULL DEFAULT now(),
    synthetic boolean NOT NULL DEFAULT false,
    CHECK (message_id IS NOT NULL OR maintenance_record_id IS NOT NULL OR incident_id IS NOT NULL)
);

CREATE TABLE knowledge_documents (
    id uuid PRIMARY KEY,
    logical_document_id uuid NOT NULL,
    title varchar(240) NOT NULL,
    filename varchar(255) NOT NULL,
    content_type varchar(160) NOT NULL,
    storage_path varchar(1024) NOT NULL,
    sha256 char(64) NOT NULL,
    version integer NOT NULL CHECK (version >= 1),
    document_type varchar(32) NOT NULL,
    model_id uuid REFERENCES equipment_models(id),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'PARSING', 'EMBEDDING', 'READY', 'FAILED', 'INACTIVE')),
    current_version boolean NOT NULL DEFAULT false,
    error_summary varchar(1000),
    synthetic boolean NOT NULL DEFAULT false,
    uploaded_by uuid REFERENCES app_users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (logical_document_id, version)
);

CREATE TABLE document_chunks (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES knowledge_documents(id),
    chunk_no integer NOT NULL CHECK (chunk_no >= 0),
    content text NOT NULL,
    location jsonb NOT NULL,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    embedding vector(768),
    embedding_model varchar(100),
    dimensions integer CHECK (dimensions IS NULL OR dimensions = 768),
    UNIQUE (document_id, chunk_no)
);

CREATE TABLE industrial_event_receipts (
    event_id uuid PRIMARY KEY,
    run_id uuid NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE industrial_run_state (
    singleton_id smallint PRIMARY KEY DEFAULT 1 CHECK (singleton_id = 1),
    current_run_id uuid,
    last_sequence bigint NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO industrial_run_state(singleton_id) VALUES (1);
