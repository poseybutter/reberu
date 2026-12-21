CREATE TABLE exp_key_state (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    source_version INTEGER NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT exp_key_state_team_id_idempotency_key_key UNIQUE (team_id, idempotency_key)
);
