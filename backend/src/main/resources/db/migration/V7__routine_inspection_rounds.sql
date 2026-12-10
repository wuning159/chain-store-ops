ALTER TABLE closing_plans
    DROP CONSTRAINT closing_plans_inspection_type_check,
    ADD CHECK (inspection_type IN ('OPENING', 'CLOSING', 'ROUTINE'));

CREATE TABLE inspection_plan_rounds (
    plan_id varchar NOT NULL REFERENCES closing_plans (id),
    round_number integer NOT NULL CHECK (round_number > 0),
    name varchar(60) NOT NULL CHECK (btrim(name) <> ''),
    starts_at time NOT NULL,
    ends_at time NOT NULL CHECK (starts_at <> ends_at),
    PRIMARY KEY (plan_id, round_number),
    UNIQUE (plan_id, name)
);

-- 历史开闭店检查保留单轮编号，巡检按计划、营业日和轮次各生成一份。
ALTER TABLE inspections
    DROP CONSTRAINT inspections_inspection_type_check,
    DROP CONSTRAINT inspections_plan_id_business_date_key,
    ADD COLUMN round_number integer NOT NULL DEFAULT 1 CHECK (round_number > 0),
    ADD COLUMN round_name varchar(60),
    ADD COLUMN available_at timestamptz,
    ADD CHECK (inspection_type IN ('OPENING', 'CLOSING', 'ROUTINE')),
    ADD CHECK (
        (inspection_type = 'ROUTINE' AND round_name IS NOT NULL AND available_at IS NOT NULL AND available_at <= due_at)
        OR (inspection_type <> 'ROUTINE' AND round_number = 1 AND round_name IS NULL AND available_at IS NULL)
    ),
    ADD UNIQUE (plan_id, business_date, round_number);
