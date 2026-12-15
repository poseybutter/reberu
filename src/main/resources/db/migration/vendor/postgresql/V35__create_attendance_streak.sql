CREATE TABLE attendance_streak (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    current_streak INTEGER NOT NULL,
    streak_start DATE NOT NULL,
    last_workday DATE NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT attendance_streak_team_id_account_id_key UNIQUE (team_id, account_id)
);
