CREATE TABLE store_groups (
    id varchar(64) PRIMARY KEY,
    organization_id varchar(64) NOT NULL REFERENCES organizations (id),
    name varchar(100) NOT NULL CHECK (btrim(name) <> ''),
    UNIQUE (id, organization_id),
    UNIQUE (organization_id, name)
);

CREATE TABLE store_group_members (
    store_id varchar(64) PRIMARY KEY,
    group_id varchar(64) NOT NULL,
    organization_id varchar(64) NOT NULL,
    FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id),
    FOREIGN KEY (group_id, organization_id) REFERENCES store_groups (id, organization_id)
);

CREATE INDEX store_group_members_group_idx ON store_group_members (group_id, store_id);

ALTER TABLE accounts
    DROP CONSTRAINT accounts_check,
    ADD COLUMN group_id varchar(64),
    ADD FOREIGN KEY (group_id, organization_id) REFERENCES store_groups (id, organization_id),
    ADD CHECK (
        (role = 'HQ' AND store_id IS NULL AND group_id IS NULL)
        OR (role = 'SUPERVISOR' AND store_id IS NULL AND group_id IS NOT NULL)
        OR (role IN ('MANAGER', 'STAFF') AND store_id IS NOT NULL AND group_id IS NULL)
    );
