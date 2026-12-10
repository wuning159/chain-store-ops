ALTER TABLE closing_plans
    ADD COLUMN inspection_type varchar NOT NULL DEFAULT 'CLOSING'
        CHECK (inspection_type IN ('OPENING', 'CLOSING'));

-- 检查单保存派发时的类型，历史闭店单使用默认值。
ALTER TABLE inspections
    ADD COLUMN inspection_type varchar NOT NULL DEFAULT 'CLOSING'
        CHECK (inspection_type IN ('OPENING', 'CLOSING'));

DROP INDEX closing_plans_template_scope_idx;
CREATE INDEX closing_plans_template_scope_idx ON closing_plans (template_id, store_id, shift_id, inspection_type)
    WHERE template_id IS NOT NULL;
