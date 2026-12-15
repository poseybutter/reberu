CREATE TABLE todo (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    day DATE NOT NULL,
    content VARCHAR(200) NOT NULL,
    done TINYINT(1) NOT NULL,
    done_on DATE,
    sort_order INT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    deleted_at DATETIME(6),
    version INT NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX todo_team_id_account_id_day_idx ON todo (team_id, account_id, day);
