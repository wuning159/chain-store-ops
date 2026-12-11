CREATE DOMAIN inspection_decimal AS numeric
    CHECK (VALUE > -1000000000 AND VALUE < 1000000000 AND scale(VALUE) <= 3);

ALTER TABLE closing_template_items
    ADD COLUMN input_type varchar NOT NULL DEFAULT 'PASS_FAIL',
    ADD COLUMN unit varchar(16),
    ADD COLUMN min_value inspection_decimal,
    ADD COLUMN max_value inspection_decimal,
    ADD COLUMN allow_not_applicable boolean NOT NULL DEFAULT false,
    ADD COLUMN severity varchar NOT NULL DEFAULT 'NORMAL' CHECK (severity IN ('NORMAL', 'HIGH', 'CRITICAL')),
    ADD COLUMN issue_sla_hours integer CHECK (issue_sla_hours BETWEEN 1 AND 720),
    ADD CHECK (
        (input_type = 'PASS_FAIL' AND unit IS NULL AND min_value IS NULL AND max_value IS NULL)
        OR (input_type = 'NUMERIC' AND creates_issue AND unit IS NOT NULL AND btrim(unit) <> ''
            AND (min_value IS NOT NULL OR max_value IS NOT NULL)
            AND (min_value IS NULL OR max_value IS NULL OR min_value <= max_value))
    ),
    ADD CHECK (creates_issue OR (severity = 'NORMAL' AND issue_sla_hours IS NULL));

-- 模板版本的规则随计划和已派检查保存，旧快照使用原有填报行为。
ALTER TABLE closing_plan_items
    ADD COLUMN input_type varchar NOT NULL DEFAULT 'PASS_FAIL',
    ADD COLUMN unit varchar(16),
    ADD COLUMN min_value inspection_decimal,
    ADD COLUMN max_value inspection_decimal,
    ADD COLUMN allow_not_applicable boolean NOT NULL DEFAULT false,
    ADD COLUMN severity varchar NOT NULL DEFAULT 'NORMAL',
    ADD COLUMN issue_sla_hours integer;

ALTER TABLE inspection_items
    ADD COLUMN input_type varchar NOT NULL DEFAULT 'PASS_FAIL',
    ADD COLUMN unit varchar(16),
    ADD COLUMN min_value inspection_decimal,
    ADD COLUMN max_value inspection_decimal,
    ADD COLUMN allow_not_applicable boolean NOT NULL DEFAULT false,
    ADD COLUMN severity varchar NOT NULL DEFAULT 'NORMAL',
    ADD COLUMN issue_sla_hours integer,
    ADD COLUMN reading inspection_decimal,
    DROP CONSTRAINT inspection_items_result_check,
    ADD CHECK (result IN ('PASS', 'FAIL', 'NOT_APPLICABLE')),
    ADD CHECK (result IS DISTINCT FROM 'NOT_APPLICABLE'
        OR (allow_not_applicable AND note IS NOT NULL AND btrim(note) <> '' AND attachment_id IS NULL)),
    ADD CHECK (CASE WHEN input_type = 'NUMERIC' AND result IN ('PASS', 'FAIL')
        THEN reading IS NOT NULL ELSE reading IS NULL END);

ALTER TABLE issues
    ADD COLUMN severity varchar NOT NULL DEFAULT 'NORMAL' CHECK (severity IN ('NORMAL', 'HIGH', 'CRITICAL'));

-- 保留视图旧字段及顺序，异常详情从原检查项取读数快照。
CREATE OR REPLACE VIEW issues_with_origin AS
SELECT u.id, u.code, u.item_id, u.store_id, u.status, u.assignee_id, u.assignee_shift_id, u.due_at, u.report_id,
       CASE WHEN u.report_id IS NULL THEN 'INSPECTION' ELSE 'AD_HOC' END AS source,
       x.inspection_id, COALESCE(r.title, x.title) AS title, COALESCE(r.area, x.area) AS area,
       COALESCE(r.business_date, i.business_date) AS business_date,
       COALESCE(r.note, x.note, '') AS found_note, COALESCE(r.attachment_id, x.attachment_id) AS found_attachment_id,
       COALESCE(r.reported_by, i.submitted_by) AS found_by_id, COALESCE(r.reported_at, i.submitted_at) AS found_at,
       u.severity, x.reading, x.unit, x.min_value, x.max_value
FROM issues u
LEFT JOIN inspection_items x ON x.id = u.item_id
LEFT JOIN inspections i ON i.id = x.inspection_id
LEFT JOIN issue_reports r ON r.id = u.report_id;
