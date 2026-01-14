CREATE TABLE songs (
    song_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    song_title TEXT NOT NULL,
    song_video TEXT,
    song_size DECIMAL(10, 2) NOT NULL,
    song_download TEXT NOT NULL,
    song_artist_id INTEGER NOT NULL,
    song_artist_name TEXT NOT NULL,
    song_artist_youtube TEXT,
    song_source INTEGER NOT NULL
);

CREATE TABLE users (
    user_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    user_device_id TEXT NOT NULL,
    user_name TEXT NOT NULL,

    user_stars INTEGER NOT NULL DEFAULT 0,
    user_stars_max INTEGER NOT NULL DEFAULT 0,
    user_demons INTEGER NOT NULL DEFAULT 0,
    user_points INTEGER NOT NULL DEFAULT 0,
    user_icon INTEGER NOT NULL DEFAULT 0,
    user_color1 INTEGER NOT NULL DEFAULT 0,
    user_color2 INTEGER NOT NULL DEFAULT 0,
    user_icon_type INTEGER NOT NULL DEFAULT 0,
    user_coins INTEGER NOT NULL DEFAULT 0,
    user_special INTEGER NOT NULL DEFAULT 0,
    user_stats_updated TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    user_system BOOLEAN NOT NULL DEFAULT FALSE -- user is blocked from authentication
);

CREATE UNIQUE INDEX users_device_id_idx ON users(user_device_id);

CREATE INDEX users_stars_order_idx ON users(user_stars DESC, user_stats_updated);
CREATE INDEX users_points_order_idx ON users(user_points DESC, user_stats_updated);

CREATE TABLE user_stat_gains (
    gain_user_id INTEGER NOT NULL REFERENCES users(user_id),
    gain_stars INTEGER NOT NULL,
    gain_demons INTEGER NOT NULL,
    gain_coins INTEGER NOT NULL,
    gain_stars_max INTEGER NOT NULL,
    gain_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    PRIMARY KEY (gain_user_id, gain_timestamp)
);

CREATE TABLE accounts (
    account_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    account_name TEXT NOT NULL,
    account_password TEXT NOT NULL,
    account_gjp2 TEXT NOT NULL,
    account_email TEXT NOT NULL,
    account_permission_level INTEGER NOT NULL DEFAULT 0,
    account_backup_filename TEXT,
    account_user_id INTEGER REFERENCES users(user_id),
    account_registration TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX accounts_user_id_idx ON accounts(account_user_id);
CREATE UNIQUE INDEX accounts_name_idx ON accounts(account_name);

CREATE TABLE sessions (
    session_ip TEXT NOT NULL,
    session_account_id INTEGER NOT NULL REFERENCES accounts(account_id),
    session_creation TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    PRIMARY KEY(session_ip, session_account_id)
);

CREATE TABLE tokens (
    token_key TEXT PRIMARY KEY NOT NULL,
    token_account_id INTEGER NOT NULL REFERENCES accounts(account_id),
    token_creation TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    token_origin_ip TEXT NOT NULL,
    token_origin_device TEXT
);

CREATE TABLE levels (
    level_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    level_name TEXT NOT NULL,
    level_description TEXT NOT NULL DEFAULT '',
    level_data_filename TEXT NOT NULL,
    level_version INTEGER NOT NULL DEFAULT 1,
    level_author_id INTEGER NOT NULL REFERENCES users(user_id),
    level_difficulty INTEGER NOT NULL DEFAULT 0,
    level_difficulty_sum INTEGER NOT NULL DEFAULT 0,
    level_difficulty_votes INTEGER NOT NULL DEFAULT 0,
    level_downloads INTEGER NOT NULL DEFAULT 0,
    level_audio_track INTEGER NOT NULL,
    level_game_version INTEGER NOT NULL,
    level_likes INTEGER NOT NULL DEFAULT 0,
    level_length INTEGER NOT NULL,
    level_stars INTEGER NOT NULL DEFAULT 0,
    level_score INTEGER NOT NULL DEFAULT 0,
    level_replay TEXT,
    level_password INTEGER NOT NULL DEFAULT 0,
    level_original INTEGER NOT NULL DEFAULT 0,
    level_two_player BOOLEAN NOT NULL,
    level_auto BOOLEAN NOT NULL,
    level_song_id INTEGER NOT NULL,
    level_capacity_string TEXT,
    level_object_count INTEGER NOT NULL,
    level_epic INTEGER NOT NULL DEFAULT 0,

    level_upload_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    level_update_date TIMESTAMP WITH TIME ZONE
);

CREATE TABLE comments (
    comment_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    comment_level_id INTEGER NOT NULL REFERENCES levels(level_id),
    comment_author_id INTEGER NOT NULL REFERENCES users(user_id),
    comment_body TEXT NOT NULL,
    comment_likes INTEGER NOT NULL DEFAULT 0,
    comment_hidden BOOLEAN NOT NULL DEFAULT FALSE,

    comment_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX comments_level_idx ON comments(comment_level_id);

CREATE TYPE level_action_types AS ENUM('like', 'stars', 'difficulty', 'report');

CREATE TABLE level_actions (
    level_action_level INTEGER NOT NULL REFERENCES levels(level_id),
    level_action_comment INTEGER REFERENCES comments(comment_id),
    level_action_ip INET NOT NULL,
    level_action_user INTEGER REFERENCES users(user_id),
    level_action_type level_action_types NOT NULL,
    level_action_value INTEGER,

    level_action_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX level_actions_ip_idx ON level_actions(level_action_level, level_action_ip, level_action_type);

CREATE TABLE map_packs (
    pack_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    pack_name TEXT NOT NULL,
    pack_levels TEXT NOT NULL,
    pack_stars INTEGER NOT NULL,
    pack_coins INTEGER NOT NULL,
    pack_difficulty INTEGER NOT NULL,
    pack_text_color TEXT NOT NULL,
    pack_bar_color TEXT NOT NULL,
    pack_added TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX map_packs_order_idx ON map_packs(pack_difficulty, pack_added);

CREATE TYPE action_types AS ENUM('level_update');

CREATE TABLE actions(
    action_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    action_by INTEGER NOT NULL REFERENCES accounts(account_id),
    action_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    action_type action_types NOT NULL,
    action_on INTEGER NOT NULL,
    action_value1 TEXT, -- custom value field
    action_value2 TEXT
);

CREATE TABLE reupload_songs (
    reupload_song_id INTEGER GENERATED BY DEFAULT AS IDENTITY (START WITH 5000000) PRIMARY KEY NOT NULL,
    reupload_song_user_id INTEGER REFERENCES users(user_id),
    reupload_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TYPE user_ban_types AS ENUM('leaderboard', 'creator', 'send', 'comment');

CREATE TABLE user_bans (
    user_ban_user_id INTEGER NOT NULL REFERENCES users(user_id),
    user_ban_type user_ban_types NOT NULL,
    
    user_ban_created TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    user_ban_created_by INTEGER NOT NULL REFERENCES accounts(account_id),

    PRIMARY KEY (user_ban_user_id, user_ban_type)
);
