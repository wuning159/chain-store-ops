CREATE TABLE attachments (
    id varchar(36) PRIMARY KEY,
    store_id varchar(64) NOT NULL REFERENCES stores (id),
    uploader_id varchar(64) NOT NULL,
    object_key varchar(64) NOT NULL UNIQUE,
    file_name varchar(255) NOT NULL,
    content_type varchar(32) NOT NULL,
    byte_size bigint NOT NULL CHECK (byte_size > 0),
    created_at timestamptz NOT NULL DEFAULT current_timestamp,
    claimed_at timestamptz,
    UNIQUE (id, store_id),
    FOREIGN KEY (uploader_id, store_id) REFERENCES accounts (id, store_id)
);
