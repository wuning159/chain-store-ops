CREATE TABLE closing_plans (
    id varchar PRIMARY KEY,
    store_id varchar NOT NULL REFERENCES stores (id),
    shift_id varchar NOT NULL,
    title varchar NOT NULL,
    template_version integer NOT NULL CHECK (template_version > 0),
    starts_on date NOT NULL,
    UNIQUE (id, store_id),
    FOREIGN KEY (shift_id, store_id) REFERENCES store_shifts (id, store_id)
);

CREATE TABLE closing_plan_items (
    plan_id varchar NOT NULL REFERENCES closing_plans (id),
    template_version integer NOT NULL CHECK (template_version > 0),
    position integer NOT NULL CHECK (position > 0),
    title varchar NOT NULL,
    area varchar NOT NULL,
    creates_issue boolean NOT NULL,
    requires_photo_on_failure boolean NOT NULL,
    PRIMARY KEY (plan_id, template_version, position)
);

CREATE TABLE inspections (
    id varchar PRIMARY KEY,
    plan_id varchar NOT NULL,
    store_id varchar NOT NULL,
    shift_id varchar NOT NULL,
    business_date date NOT NULL,
    title varchar NOT NULL,
    shift_name varchar NOT NULL,
    template_version integer NOT NULL CHECK (template_version > 0),
    due_at timestamptz NOT NULL,
    submitted_by varchar,
    submitted_at timestamptz,
    CHECK ((submitted_by IS NULL) = (submitted_at IS NULL)),
    FOREIGN KEY (plan_id, store_id) REFERENCES closing_plans (id, store_id),
    FOREIGN KEY (shift_id, store_id) REFERENCES store_shifts (id, store_id),
    FOREIGN KEY (submitted_by, store_id) REFERENCES accounts (id, store_id),
    UNIQUE (plan_id, business_date),
    UNIQUE (id, store_id)
);

CREATE INDEX inspections_workspace_idx ON inspections (store_id, business_date);

CREATE TABLE inspection_items (
    id varchar PRIMARY KEY,
    inspection_id varchar NOT NULL,
    store_id varchar NOT NULL,
    position integer NOT NULL CHECK (position > 0),
    title varchar NOT NULL,
    area varchar NOT NULL,
    creates_issue boolean NOT NULL,
    requires_photo_on_failure boolean NOT NULL,
    result varchar CHECK (result IN ('PASS', 'FAIL')),
    note varchar,
    attachment_id varchar UNIQUE,
    CHECK (result IS DISTINCT FROM 'FAIL' OR NOT requires_photo_on_failure OR attachment_id IS NOT NULL),
    FOREIGN KEY (inspection_id, store_id) REFERENCES inspections (id, store_id),
    FOREIGN KEY (attachment_id, store_id) REFERENCES attachments (id, store_id),
    UNIQUE (inspection_id, position),
    UNIQUE (id, store_id)
);

CREATE SEQUENCE issue_code_sequence START WITH 42;

CREATE TABLE issues (
    id varchar PRIMARY KEY,
    code varchar NOT NULL UNIQUE,
    item_id varchar NOT NULL UNIQUE,
    store_id varchar NOT NULL,
    status varchar NOT NULL CHECK (status IN ('IN_PROGRESS', 'AWAITING_ACCEPTANCE', 'AWAITING_REVIEW', 'CLOSED')),
    assignee_id varchar NOT NULL,
    assignee_shift_id varchar NOT NULL,
    FOREIGN KEY (item_id, store_id) REFERENCES inspection_items (id, store_id),
    FOREIGN KEY (assignee_id, store_id) REFERENCES accounts (id, store_id),
    FOREIGN KEY (assignee_shift_id, store_id) REFERENCES store_shifts (id, store_id),
    UNIQUE (id, store_id)
);

CREATE INDEX issues_store_status_idx ON issues (store_id, status);

CREATE TABLE issue_handovers (
    id varchar PRIMARY KEY,
    sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    issue_id varchar NOT NULL,
    store_id varchar NOT NULL,
    target_shift_id varchar NOT NULL,
    done varchar NOT NULL,
    next varchar NOT NULL,
    requested_by varchar NOT NULL,
    requested_at timestamptz NOT NULL,
    accepted_by varchar,
    accepted_at timestamptz,
    CHECK ((accepted_by IS NULL) = (accepted_at IS NULL)),
    FOREIGN KEY (issue_id, store_id) REFERENCES issues (id, store_id),
    FOREIGN KEY (target_shift_id, store_id) REFERENCES store_shifts (id, store_id),
    FOREIGN KEY (requested_by, store_id) REFERENCES accounts (id, store_id),
    FOREIGN KEY (accepted_by, store_id) REFERENCES accounts (id, store_id)
);

CREATE UNIQUE INDEX issue_handovers_pending_idx ON issue_handovers (issue_id) WHERE accepted_at IS NULL;
CREATE INDEX issue_handovers_history_idx ON issue_handovers (issue_id, sequence DESC);

CREATE TABLE issue_attempts (
    id varchar PRIMARY KEY,
    issue_id varchar NOT NULL,
    store_id varchar NOT NULL,
    sequence integer NOT NULL CHECK (sequence > 0),
    note varchar NOT NULL,
    attachment_id varchar NOT NULL UNIQUE,
    submitted_by varchar NOT NULL,
    submitted_at timestamptz NOT NULL,
    decision varchar CHECK (decision IN ('APPROVE', 'RETURN')),
    reason varchar,
    reviewed_by varchar,
    reviewed_at timestamptz,
    CHECK ((decision IS NULL) = (reviewed_by IS NULL) AND (decision IS NULL) = (reviewed_at IS NULL)),
    CHECK (decision IS DISTINCT FROM 'RETURN' OR NULLIF(btrim(reason), '') IS NOT NULL),
    FOREIGN KEY (issue_id, store_id) REFERENCES issues (id, store_id),
    FOREIGN KEY (attachment_id, store_id) REFERENCES attachments (id, store_id),
    FOREIGN KEY (submitted_by, store_id) REFERENCES accounts (id, store_id),
    FOREIGN KEY (reviewed_by, store_id) REFERENCES accounts (id, store_id),
    UNIQUE (issue_id, sequence)
);

CREATE TABLE issue_events (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    issue_id varchar NOT NULL REFERENCES issues (id),
    type varchar NOT NULL CHECK (type IN ('CREATED', 'HANDOVER_REQUESTED', 'HANDOVER_ACCEPTED',
        'FIX_SUBMITTED', 'FIX_RESUBMITTED', 'RETURNED', 'CLOSED')),
    actor_id varchar NOT NULL REFERENCES accounts (id),
    occurred_at timestamptz NOT NULL,
    note varchar
);

CREATE INDEX issue_events_timeline_idx ON issue_events (issue_id, id);
