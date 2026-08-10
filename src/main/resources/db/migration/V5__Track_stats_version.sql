ALTER TABLE user_stat_gains
    -- match the users table default value
    ADD COLUMN game_version INTEGER NOT NULL DEFAULT 0;