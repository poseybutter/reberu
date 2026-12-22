CREATE TABLE level_reward_unlock (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    level INTEGER NOT NULL,
    unlocked_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT level_reward_unlock_team_id_account_id_level_key UNIQUE (team_id, account_id, level)
);
