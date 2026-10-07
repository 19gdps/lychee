ALTER TYPE action_types ADD VALUE 'account_delete';

ALTER TABLE accounts
    ADD COLUMN deletion_queued TIMESTAMP WITH TIME ZONE,
    ADD COLUMN deletion_key TEXT,
    ADD COLUMN deletion_requested TIMESTAMP WITH TIME ZONE;
