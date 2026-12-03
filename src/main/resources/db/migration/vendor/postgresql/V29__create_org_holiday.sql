CREATE TABLE org_holiday (
    id CHAR(36) NOT NULL,
    org_id CHAR(36) NOT NULL,
    day DATE NOT NULL,
    name VARCHAR(40) NOT NULL,
    created_by CHAR(36),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version INT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT org_holiday_org_id_day_key UNIQUE (org_id, day)
);
