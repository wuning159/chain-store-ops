CREATE TABLE closing_templates (
    id varchar PRIMARY KEY,
    organization_id varchar NOT NULL REFERENCES organizations (id),
    current_version integer NOT NULL CHECK (current_version > 0)
);

CREATE INDEX closing_templates_organization_idx ON closing_templates (organization_id);

CREATE TABLE closing_template_versions (
    template_id varchar NOT NULL REFERENCES closing_templates (id),
    version integer NOT NULL CHECK (version > 0),
    title varchar NOT NULL,
    PRIMARY KEY (template_id, version)
);

CREATE TABLE closing_template_items (
    template_id varchar NOT NULL,
    version integer NOT NULL,
    position integer NOT NULL CHECK (position > 0),
    title varchar NOT NULL,
    area varchar NOT NULL,
    creates_issue boolean NOT NULL,
    requires_photo_on_failure boolean NOT NULL,
    PRIMARY KEY (template_id, version, position),
    FOREIGN KEY (template_id, version) REFERENCES closing_template_versions (template_id, version)
);

ALTER TABLE closing_plans
    ADD COLUMN template_id varchar REFERENCES closing_templates (id),
    ADD COLUMN ends_before date,
    ADD CONSTRAINT closing_plan_date_range_check CHECK (ends_before IS NULL OR ends_before >= starts_on);

CREATE INDEX closing_plans_template_scope_idx ON closing_plans (template_id, store_id, shift_id)
    WHERE template_id IS NOT NULL;

-- 计划可以从某个营业日切换版本，补生成旧日期时仍使用该日期生效的版本。
CREATE TABLE closing_plan_revisions (
    plan_id varchar NOT NULL REFERENCES closing_plans (id),
    effective_on date NOT NULL,
    template_version integer NOT NULL CHECK (template_version > 0),
    title varchar NOT NULL,
    PRIMARY KEY (plan_id, effective_on)
);
