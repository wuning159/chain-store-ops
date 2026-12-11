ALTER TABLE issue_notifications DROP CONSTRAINT issue_notifications_kind_check,
    ADD CHECK (kind IN ('HANDOVER_REQUESTED', 'REVIEW_REQUESTED', 'FIX_RETURNED',
        'ISSUE_CLOSED', 'REASSIGNED', 'ISSUE_OVERDUE', 'REPORT_ASSIGNED', 'ISSUE_ESCALATED'));

CREATE TABLE issue_webhook_deliveries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    target_id varchar(64) NOT NULL,
    target_fingerprint varchar(64) NOT NULL,
    kind varchar NOT NULL CHECK (kind IN ('HANDOVER_REQUESTED', 'REVIEW_REQUESTED', 'FIX_RETURNED',
        'ISSUE_OVERDUE', 'ISSUE_ESCALATED')),
    source_id varchar NOT NULL,
    issue_id varchar NOT NULL,
    issue_code varchar NOT NULL,
    store_id varchar NOT NULL,
    store_name varchar NOT NULL,
    occurred_at timestamptz NOT NULL,
    due_at timestamptz NOT NULL,
    state varchar NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'DELIVERED', 'FAILED', 'CANCELLED')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL,
    claim_token uuid,
    last_error varchar(48),
    FOREIGN KEY (issue_id, store_id) REFERENCES issues (id, store_id),
    UNIQUE (target_id, kind, source_id),
    CHECK (state = 'PENDING' OR claim_token IS NULL)
);

CREATE INDEX issue_webhook_deliveries_pending_idx
    ON issue_webhook_deliveries (target_id, target_fingerprint, kind, next_attempt_at, occurred_at, id)
    WHERE state = 'PENDING';
