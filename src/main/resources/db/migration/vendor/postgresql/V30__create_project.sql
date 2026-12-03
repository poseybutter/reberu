CREATE TABLE project (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    name VARCHAR(40) NOT NULL,
    description VARCHAR(1000),
    lead_id CHAR(36),
    start_date DATE,
    end_date DATE,
    state VARCHAR(40) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version INT NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX project_team_id_state_created_at_idx ON project (team_id, state, created_at);

CREATE TABLE project_member (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    project_id CHAR(36) NOT NULL,
    account_id CHAR(36) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT project_member_team_id_project_id_account_id_key UNIQUE (team_id, project_id, account_id)
);

CREATE INDEX project_member_team_id_account_id_idx ON project_member (team_id, account_id);

CREATE TABLE project_field_value (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    project_id CHAR(36) NOT NULL,
    field_id CHAR(36) NOT NULL,
    content VARCHAR(2000) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT project_field_value_team_id_project_id_field_id_key UNIQUE (team_id, project_id, field_id)
);
