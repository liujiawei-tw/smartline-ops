ALTER TABLE app_users ADD COLUMN auth_version bigint NOT NULL DEFAULT 0;
ALTER TABLE app_users ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now();

CREATE TABLE user_account_events (
    id uuid PRIMARY KEY,
    actor_user_id uuid REFERENCES app_users(id),
    target_user_id uuid NOT NULL REFERENCES app_users(id),
    action varchar(32) NOT NULL CHECK (action IN ('CREATE', 'UPDATE', 'RESET_PASSWORD', 'CHANGE_PASSWORD', 'BOOTSTRAP')),
    previous_role varchar(32),
    new_role varchar(32),
    previous_enabled boolean,
    new_enabled boolean,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_user_account_events_target_time ON user_account_events(target_user_id, created_at DESC);
