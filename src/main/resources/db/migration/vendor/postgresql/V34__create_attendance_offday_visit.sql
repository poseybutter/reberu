CREATE TABLE attendance_offday_visit (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    day DATE NOT NULL,
    first_visit_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT attendance_offday_visit_team_id_account_id_day_key UNIQUE (team_id, account_id, day)
);
