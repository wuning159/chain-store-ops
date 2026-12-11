-- 专项不关联派单计划，已发布计划与原检查仍保持原外键和去重规则。
ALTER TABLE inspections
    ALTER COLUMN plan_id DROP NOT NULL,
    DROP CONSTRAINT inspections_inspection_type_check,
    ADD COLUMN spot_request_id uuid,
    ADD COLUMN spot_supervisor_id varchar(64),
    ADD COLUMN spot_assignee_id varchar(64),
    ADD COLUMN spot_template_id varchar,
    ADD FOREIGN KEY (spot_supervisor_id, store_id) REFERENCES account_store_history (account_id, store_id),
    ADD FOREIGN KEY (spot_assignee_id, store_id) REFERENCES account_store_history (account_id, store_id),
    ADD FOREIGN KEY (spot_template_id, template_version) REFERENCES closing_template_versions (template_id, version),
    ADD CHECK (inspection_type IN ('OPENING', 'CLOSING', 'ROUTINE', 'SPOT')),
    ADD CHECK (
        (inspection_type = 'SPOT' AND plan_id IS NULL
            AND num_nonnulls(spot_request_id, spot_supervisor_id, spot_assignee_id, spot_template_id) = 4
            AND (submitted_by IS NULL OR submitted_by = spot_supervisor_id))
        OR (inspection_type <> 'SPOT' AND plan_id IS NOT NULL
            AND num_nonnulls(spot_request_id, spot_supervisor_id, spot_assignee_id, spot_template_id) = 0)
    );

CREATE UNIQUE INDEX inspections_spot_request_idx ON inspections (spot_supervisor_id, spot_request_id)
    WHERE inspection_type = 'SPOT';
