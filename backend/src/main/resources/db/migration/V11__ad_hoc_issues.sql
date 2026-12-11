-- 上报信息固定在发现时，转派和调店只改变后续处理关系。
CREATE TABLE issue_reports (
    id varchar PRIMARY KEY,
    store_id varchar NOT NULL REFERENCES stores (id),
    reported_by varchar NOT NULL,
    request_id uuid NOT NULL,
    business_date date NOT NULL,
    reported_at timestamptz NOT NULL,
    title varchar(120) NOT NULL,
    area varchar(80) NOT NULL,
    note varchar(2000) NOT NULL,
    attachment_id varchar UNIQUE,
    initial_account_id varchar NOT NULL,
    initial_shift_id varchar NOT NULL,
    UNIQUE (store_id, reported_by, request_id),
    UNIQUE (id, store_id),
    FOREIGN KEY (reported_by, store_id) REFERENCES account_store_history (account_id, store_id),
    FOREIGN KEY (initial_account_id, store_id) REFERENCES account_store_history (account_id, store_id),
    FOREIGN KEY (initial_shift_id, store_id) REFERENCES store_shifts (id, store_id),
    FOREIGN KEY (attachment_id, store_id) REFERENCES attachments (id, store_id)
);

CREATE INDEX issue_reports_store_date_idx ON issue_reports (store_id, business_date);

ALTER TABLE issues
    ALTER COLUMN item_id DROP NOT NULL,
    ADD COLUMN report_id varchar UNIQUE,
    ADD FOREIGN KEY (report_id, store_id) REFERENCES issue_reports (id, store_id),
    ADD CHECK (num_nonnulls(item_id, report_id) = 1);

-- 工作台、跟进和消息共用来源投影，检查异常继续读取原检查快照。
CREATE VIEW issues_with_origin AS
SELECT u.*, CASE WHEN u.report_id IS NULL THEN 'INSPECTION' ELSE 'AD_HOC' END AS source,
       x.inspection_id, COALESCE(r.title, x.title) AS title, COALESCE(r.area, x.area) AS area,
       COALESCE(r.business_date, i.business_date) AS business_date,
       COALESCE(r.note, x.note, '') AS found_note, COALESCE(r.attachment_id, x.attachment_id) AS found_attachment_id,
       COALESCE(r.reported_by, i.submitted_by) AS found_by_id, COALESCE(r.reported_at, i.submitted_at) AS found_at
FROM issues u
LEFT JOIN inspection_items x ON x.id = u.item_id
LEFT JOIN inspections i ON i.id = x.inspection_id
LEFT JOIN issue_reports r ON r.id = u.report_id;

ALTER TABLE issue_notifications DROP CONSTRAINT issue_notifications_kind_check,
    ADD CHECK (kind IN ('HANDOVER_REQUESTED', 'REVIEW_REQUESTED', 'FIX_RETURNED',
        'ISSUE_CLOSED', 'REASSIGNED', 'ISSUE_OVERDUE', 'REPORT_ASSIGNED'));
