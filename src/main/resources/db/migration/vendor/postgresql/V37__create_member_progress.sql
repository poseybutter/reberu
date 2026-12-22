CREATE TABLE member_progress (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    total_exp INTEGER NOT NULL,
    level INTEGER NOT NULL,
    season CHAR(7) NOT NULL,
    season_exp INTEGER NOT NULL,
    version INTEGER NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT member_progress_team_id_account_id_key UNIQUE (team_id, account_id)
);
