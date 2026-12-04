-- 對話重試回執不含服務密鑰；相同請求保留原訊息及已完成結果。
CREATE TABLE chat_message_requests (
    session_id UUID NOT NULL REFERENCES chat_sessions(id),
    client_request_id UUID NOT NULL,
    payload JSONB NOT NULL,
    reply JSONB,
    status VARCHAR(16) NOT NULL DEFAULT 'PREPARING' CHECK (status IN ('PREPARING','EXECUTING','COMPLETE')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (session_id, client_request_id)
);
