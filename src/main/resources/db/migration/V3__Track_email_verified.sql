CREATE INDEX auth_attempt_by_username_idx ON auth_attempts(username);

ALTER TABLE accounts ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE;
