ALTER TABLE closing_plans
    ADD COLUMN frequency varchar NOT NULL DEFAULT 'DAILY',
    ADD COLUMN weekday_mask integer NOT NULL DEFAULT 0,
    ADD COLUMN month_day integer,
    ADD COLUMN generated_through date,
    ADD CONSTRAINT closing_plans_frequency_check CHECK (
        (frequency = 'DAILY' AND weekday_mask = 0 AND month_day IS NULL)
        OR (frequency = 'WEEKLY' AND weekday_mask BETWEEN 1 AND 127 AND month_day IS NULL)
        OR (frequency = 'MONTHLY' AND weekday_mask = 0 AND month_day IS NOT NULL AND month_day BETWEEN 1 AND 31)
    );

-- 沿用升级前的补派起点，保留既有任务及其营业日。
UPDATE closing_plans p SET generated_through = previous.last_date
FROM (SELECT plan_id, max(business_date) AS last_date FROM inspections GROUP BY plan_id) previous
WHERE p.id = previous.plan_id;

CREATE TABLE inspection_exemptions (
    store_id varchar NOT NULL REFERENCES stores (id),
    business_date date NOT NULL,
    kind varchar NOT NULL CHECK (kind IN ('CLOSED', 'EXEMPT')),
    PRIMARY KEY (store_id, business_date)
);
