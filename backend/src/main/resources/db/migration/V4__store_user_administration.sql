ALTER TABLE accounts
    ADD COLUMN enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN can_manage boolean NOT NULL DEFAULT false,
    ADD COLUMN must_change_password boolean NOT NULL DEFAULT false,
    ADD COLUMN session_version bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT accounts_management_role_check CHECK (NOT can_manage OR role = 'HQ'),
    ADD CONSTRAINT accounts_id_organization_key UNIQUE (id, organization_id);

UPDATE accounts SET can_manage = true
WHERE id = 'hq' AND organization_id = 'org-demo' AND role = 'HQ';

-- 调店后，旧店单据继续引用员工曾在该店任职的关系。
CREATE TABLE account_store_history (
    account_id varchar(64) NOT NULL,
    store_id varchar(64) NOT NULL,
    organization_id varchar(64) NOT NULL,
    PRIMARY KEY (account_id, store_id),
    FOREIGN KEY (account_id, organization_id) REFERENCES accounts (id, organization_id),
    FOREIGN KEY (store_id, organization_id) REFERENCES stores (id, organization_id)
);

INSERT INTO account_store_history (account_id, store_id, organization_id)
SELECT id, store_id, organization_id FROM accounts WHERE store_id IS NOT NULL;

CREATE FUNCTION record_account_store() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.store_id IS NOT NULL THEN
        INSERT INTO account_store_history (account_id, store_id, organization_id)
        VALUES (NEW.id, NEW.store_id, NEW.organization_id) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER account_store_history_trigger
AFTER INSERT OR UPDATE OF store_id ON accounts FOR EACH ROW EXECUTE FUNCTION record_account_store();

ALTER TABLE attachments DROP CONSTRAINT attachments_uploader_id_store_id_fkey,
    ADD FOREIGN KEY (uploader_id, store_id) REFERENCES account_store_history (account_id, store_id);
ALTER TABLE inspections DROP CONSTRAINT inspections_submitted_by_store_id_fkey,
    ADD FOREIGN KEY (submitted_by, store_id) REFERENCES account_store_history (account_id, store_id);
ALTER TABLE issues DROP CONSTRAINT issues_assignee_id_store_id_fkey,
    ADD FOREIGN KEY (assignee_id, store_id) REFERENCES account_store_history (account_id, store_id);
ALTER TABLE issue_handovers DROP CONSTRAINT issue_handovers_requested_by_store_id_fkey,
    DROP CONSTRAINT issue_handovers_accepted_by_store_id_fkey,
    ADD FOREIGN KEY (requested_by, store_id) REFERENCES account_store_history (account_id, store_id),
    ADD FOREIGN KEY (accepted_by, store_id) REFERENCES account_store_history (account_id, store_id),
    ADD COLUMN cancelled_at timestamptz,
    ADD CHECK (cancelled_at IS NULL OR accepted_at IS NULL);
ALTER TABLE issue_attempts DROP CONSTRAINT issue_attempts_submitted_by_store_id_fkey,
    DROP CONSTRAINT issue_attempts_reviewed_by_store_id_fkey,
    ADD FOREIGN KEY (submitted_by, store_id) REFERENCES account_store_history (account_id, store_id),
    ADD FOREIGN KEY (reviewed_by, store_id) REFERENCES account_store_history (account_id, store_id);

DROP INDEX issue_handovers_pending_idx;
CREATE UNIQUE INDEX issue_handovers_pending_idx ON issue_handovers (issue_id)
    WHERE accepted_at IS NULL AND cancelled_at IS NULL;

ALTER TABLE issue_events DROP CONSTRAINT issue_events_type_check,
    ADD CHECK (type IN ('CREATED', 'HANDOVER_REQUESTED', 'HANDOVER_ACCEPTED',
        'FIX_SUBMITTED', 'FIX_RESUBMITTED', 'RETURNED', 'CLOSED', 'REASSIGNED'));

CREATE INDEX issues_open_assignee_idx ON issues (assignee_id) WHERE status <> 'CLOSED';
