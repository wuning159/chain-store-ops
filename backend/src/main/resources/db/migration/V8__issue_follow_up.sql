ALTER TABLE issues ADD COLUMN due_at timestamptz;

-- 已有异常单以原检查提交时间补算时限，保留当时的处理记录。
UPDATE issues u
SET due_at = i.submitted_at + interval '24 hours'
FROM inspection_items x JOIN inspections i ON i.id = x.inspection_id
WHERE x.id = u.item_id;

ALTER TABLE issues ALTER COLUMN due_at SET NOT NULL;

CREATE INDEX issues_open_store_due_idx ON issues (store_id, due_at, id)
    WHERE status <> 'CLOSED';

ALTER TABLE issue_events DROP CONSTRAINT issue_events_type_check,
    ADD CHECK (type IN ('CREATED', 'HANDOVER_REQUESTED', 'HANDOVER_ACCEPTED',
        'FIX_SUBMITTED', 'FIX_RESUBMITTED', 'RETURNED', 'CLOSED', 'REASSIGNED', 'FOLLOW_UP_NOTED'));
