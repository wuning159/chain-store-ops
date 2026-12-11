CREATE TABLE issue_notifications (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    issue_id varchar NOT NULL,
    store_id varchar NOT NULL,
    recipient_id varchar NOT NULL,
    kind varchar NOT NULL CHECK (kind IN ('HANDOVER_REQUESTED', 'REVIEW_REQUESTED', 'FIX_RETURNED',
        'ISSUE_CLOSED', 'REASSIGNED', 'ISSUE_OVERDUE')),
    source_id varchar NOT NULL,
    created_at timestamptz NOT NULL,
    read_at timestamptz,
    FOREIGN KEY (issue_id, store_id) REFERENCES issues (id, store_id),
    FOREIGN KEY (recipient_id, store_id) REFERENCES account_store_history (account_id, store_id),
    UNIQUE (recipient_id, kind, source_id)
);

CREATE INDEX issue_notifications_recipient_idx
    ON issue_notifications (recipient_id, store_id, created_at DESC, id DESC);
CREATE INDEX issue_notifications_unread_idx
    ON issue_notifications (recipient_id, store_id) WHERE read_at IS NULL;
