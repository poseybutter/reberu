CREATE TABLE todo (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    day DATE NOT NULL,
    content VARCHAR(200) NOT NULL,
    done BOOLEAN NOT NULL,
    done_on DATE,
    sort_order INTEGER NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    version INTEGER NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX todo_team_id_account_id_day_idx ON todo (team_id, account_id, day);
