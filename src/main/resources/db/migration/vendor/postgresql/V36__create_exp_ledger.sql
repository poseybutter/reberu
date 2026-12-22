CREATE TABLE exp_ledger (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    source VARCHAR(40) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    seq INTEGER NOT NULL,
    amount INTEGER NOT NULL,
    season CHAR(7) NOT NULL,
    occurred_on DATE NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT exp_ledger_team_id_idempotency_key_seq_key UNIQUE (team_id, idempotency_key, seq)
);

CREATE INDEX exp_ledger_team_id_account_id_season_idx ON exp_ledger (team_id, account_id, season);

CREATE INDEX exp_ledger_team_id_account_id_source_occurred_on_idx
    ON exp_ledger (team_id, account_id, source, occurred_on);
