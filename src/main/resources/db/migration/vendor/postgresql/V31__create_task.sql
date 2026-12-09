CREATE TABLE task (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    project_id CHAR(36) NOT NULL,
    title VARCHAR(200) NOT NULL,
    description TEXT,
    assignee_id CHAR(36),
    priority VARCHAR(40) NOT NULL,
    state VARCHAR(40) NOT NULL,
    start_date DATE NOT NULL,
    due_date DATE NOT NULL,
    important BOOLEAN NOT NULL,
    in_report BOOLEAN NOT NULL,
    done_at TIMESTAMP(6),
    created_by CHAR(36) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    version INTEGER NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX task_team_id_state_due_date_idx ON task (team_id, state, due_date);
CREATE INDEX task_team_id_assignee_id_state_idx ON task (team_id, assignee_id, state);
CREATE INDEX task_team_id_project_id_idx ON task (team_id, project_id);

CREATE TABLE task_item (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    task_id CHAR(36) NOT NULL,
    content VARCHAR(500) NOT NULL,
    effort_minutes INTEGER NOT NULL,
    done BOOLEAN NOT NULL,
    sort_order INTEGER NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    PRIMARY KEY (id)
);

CREATE INDEX task_item_team_id_task_id_idx ON task_item (team_id, task_id);

CREATE TABLE task_label_link (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    task_id CHAR(36) NOT NULL,
    label_id CHAR(36) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT task_label_link_team_id_task_id_label_id_key UNIQUE (team_id, task_id, label_id)
);

CREATE TABLE task_field_value (
    id CHAR(36) NOT NULL,
    team_id CHAR(36) NOT NULL,
    task_id CHAR(36) NOT NULL,
    field_id CHAR(36) NOT NULL,
    content VARCHAR(2000) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT task_field_value_team_id_task_id_field_id_key UNIQUE (team_id, task_id, field_id)
);
