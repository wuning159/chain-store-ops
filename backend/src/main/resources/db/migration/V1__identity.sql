CREATE TABLE organizations (
    id varchar(64) PRIMARY KEY,
    name text NOT NULL
);

CREATE TABLE stores (
    id varchar(64) PRIMARY KEY,
    organization_id varchar(64) NOT NULL REFERENCES organizations(id),
    name text NOT NULL,
    zone_id text NOT NULL,
    business_day_start time NOT NULL,
    UNIQUE (id, organization_id)
);

CREATE TABLE store_shifts (
    id varchar(64) PRIMARY KEY,
    store_id varchar(64) NOT NULL REFERENCES stores(id),
    name text NOT NULL,
    starts_at time NOT NULL,
    ends_at time NOT NULL,
    UNIQUE (id, store_id),
    CHECK (starts_at <> ends_at)
);

CREATE TABLE accounts (
    id varchar(64) PRIMARY KEY,
    organization_id varchar(64) NOT NULL REFERENCES organizations(id),
    store_id varchar(64),
    username text NOT NULL UNIQUE,
    display_name text NOT NULL,
    role varchar(16) NOT NULL,
    password_hash text NOT NULL,
    UNIQUE (id, store_id),
    FOREIGN KEY (store_id, organization_id) REFERENCES stores(id, organization_id),
    CHECK (
        (role = 'HQ' AND store_id IS NULL)
        OR (role IN ('MANAGER', 'STAFF') AND store_id IS NOT NULL)
    )
);

CREATE TABLE staff_shifts (
    account_id varchar(64) NOT NULL,
    store_id varchar(64) NOT NULL,
    shift_id varchar(64) NOT NULL,
    PRIMARY KEY (account_id, shift_id),
    FOREIGN KEY (account_id, store_id) REFERENCES accounts(id, store_id),
    FOREIGN KEY (shift_id, store_id) REFERENCES store_shifts(id, store_id)
);
