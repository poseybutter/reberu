CREATE TABLE attendance (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    workday DATE NOT NULL,
    checked_in_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT attendance_team_id_account_id_workday_key UNIQUE (team_id, account_id, workday)
);
