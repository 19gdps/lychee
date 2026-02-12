CREATE EXTENSION IF NOT EXISTS citext;

CREATE TABLE songs (
    song_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    song_title TEXT NOT NULL,
    song_video TEXT,
    song_size DECIMAL(10, 2) NOT NULL,
    song_download TEXT NOT NULL,
    song_artist_id INTEGER NOT NULL,
    song_artist_name TEXT NOT NULL,
    song_artist_youtube TEXT
);

CREATE TABLE users (
    user_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    user_device_id TEXT,
    user_name TEXT NOT NULL,

    user_stars INTEGER NOT NULL DEFAULT 0,
    user_stars_max INTEGER NOT NULL DEFAULT 0,
    user_diamonds INTEGER NOT NULL DEFAULT 0,
    user_demons INTEGER NOT NULL DEFAULT 0,
    user_coins INTEGER NOT NULL DEFAULT 0,
    user_points INTEGER NOT NULL DEFAULT 0,
    user_icon INTEGER NOT NULL DEFAULT 0,
    user_color1 INTEGER NOT NULL DEFAULT 0,
    user_color2 INTEGER NOT NULL DEFAULT 0,
    user_color3 INTEGER NOT NULL DEFAULT 0,
    user_icon_type INTEGER NOT NULL DEFAULT 0,
    user_special INTEGER NOT NULL DEFAULT 0,
    user_star_info TEXT NOT NULL DEFAULT '',
    user_demon_info TEXT NOT NULL DEFAULT '',

    user_stats_version INTEGER NOT NULL DEFAULT 0,
    user_updated_ip INET,

    user_cube INTEGER NOT NULL DEFAULT 0,
    user_ship INTEGER NOT NULL DEFAULT 0,
    user_ball INTEGER NOT NULL DEFAULT 0,
    user_ufo INTEGER NOT NULL DEFAULT 0,
    user_wave INTEGER NOT NULL DEFAULT 0,
    user_robot INTEGER NOT NULL DEFAULT 0,
    user_spider INTEGER NOT NULL DEFAULT 0,
    user_swing INTEGER NOT NULL DEFAULT 0,
    user_jetpack INTEGER NOT NULL DEFAULT 0,
    user_explosion INTEGER NOT NULL DEFAULT 0,

    user_system BOOLEAN NOT NULL DEFAULT FALSE,

    user_created TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    user_stats_updated TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX users_device_id_idx ON users(user_device_id);

CREATE INDEX users_stars_order_idx ON users(user_stars DESC, user_stats_updated);
CREATE INDEX users_points_order_idx ON users(user_points DESC, user_stats_updated);

CREATE TABLE user_stat_gains (
    gain_user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    gain_stars INTEGER NOT NULL,
    gain_demons INTEGER NOT NULL,
    gain_coins INTEGER NOT NULL,
    gain_stars_max INTEGER NOT NULL,
    gain_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    PRIMARY KEY (gain_user_id, gain_timestamp)
);

CREATE TABLE accounts (
    account_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    account_name CITEXT UNIQUE NOT NULL,
    account_password TEXT NOT NULL,
    account_gjp2 TEXT,
    account_email TEXT NOT NULL,
    account_permission_level INTEGER NOT NULL DEFAULT 0,
    account_was_mod BOOLEAN NOT NULL DEFAULT FALSE,
    account_backup_filename TEXT,
    account_disabled BOOLEAN NOT NULL DEFAULT FALSE,
    account_last_ip INET,
    account_reset_key TEXT,
    account_reset_time TIMESTAMP WITH TIME ZONE,
    account_youtube TEXT DEFAULT '',
    account_twitch TEXT DEFAULT '',
    account_twitter TEXT DEFAULT '',
    account_legacy_token TEXT,
    account_legacy_gjp2 TEXT,
    account_message_status INTEGER NOT NULL DEFAULT 0,
    account_friend_status INTEGER NOT NULL DEFAULT 0,
    account_comment_status INTEGER NOT NULL DEFAULT 0,

    account_user_id INTEGER UNIQUE REFERENCES users(user_id) ON DELETE SET NULL,
    account_registration TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE sessions (
    session_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    session_ip INET NOT NULL,
    session_account_id INTEGER NOT NULL REFERENCES accounts(account_id) ON DELETE CASCADE,
    session_creation TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX sessions_account_idx ON sessions(session_account_id, session_ip);

CREATE TABLE tokens (
    token_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    token_key TEXT UNIQUE NOT NULL,
    token_account_id INTEGER NOT NULL REFERENCES accounts(account_id) ON DELETE CASCADE,
    token_creation TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    token_origin_ip TEXT NOT NULL,
    token_origin_device TEXT
);

CREATE INDEX tokens_account_idx ON tokens(token_account_id);

CREATE TABLE levels (
    level_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    level_name TEXT NOT NULL,
    level_description TEXT NOT NULL DEFAULT '',
    level_data_filename TEXT NOT NULL,
    level_version INTEGER NOT NULL DEFAULT 1,
    level_author_id INTEGER NOT NULL REFERENCES users(user_id),
    level_difficulty INTEGER NOT NULL DEFAULT 0,
    level_difficulty_auto BOOLEAN NOT NULL DEFAULT FALSE,
    level_difficulty_demon BOOLEAN NOT NULL DEFAULT FALSE,
    level_downloads INTEGER NOT NULL DEFAULT 0,
    level_audio_track INTEGER NOT NULL,
    level_game_version INTEGER NOT NULL,
    level_likes INTEGER NOT NULL DEFAULT 0,
    level_length INTEGER NOT NULL,
    level_stars INTEGER NOT NULL DEFAULT 0,
    level_rating INTEGER NOT NULL DEFAULT 0,
    level_rate_date TIMESTAMP WITH TIME ZONE,
    level_replay TEXT,
    level_password INTEGER NOT NULL DEFAULT 0,
    level_original INTEGER NOT NULL DEFAULT 0,
    level_two_player BOOLEAN NOT NULL,
    level_auto BOOLEAN NOT NULL,
    level_song_id INTEGER NOT NULL,
    level_capacity_string TEXT,
    level_object_count INTEGER NOT NULL,
    level_epic INTEGER NOT NULL DEFAULT 0,
    level_unlisted BOOLEAN NOT NULL DEFAULT FALSE,
    level_disable_points BOOLEAN NOT NULL DEFAULT FALSE,
    level_upload_ip INET,

    level_upload_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    level_update_date TIMESTAMP WITH TIME ZONE
);

CREATE TABLE comments (
    comment_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    comment_level_id INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    comment_author_id INTEGER NOT NULL REFERENCES users(user_id),
    comment_body TEXT NOT NULL,
    comment_likes INTEGER NOT NULL DEFAULT 0,
    comment_hidden BOOLEAN NOT NULL DEFAULT FALSE,
    comment_percent INTEGER NOT NULL DEFAULT 0,
    comment_ip INET,

    comment_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX comments_level_idx ON comments(comment_level_id);

CREATE TYPE level_action_types AS ENUM('like', 'download', 'stars', 'difficulty', 'report');

CREATE TABLE level_actions (
    level_action_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    level_action_level INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    level_action_ip INET,
    level_action_user INTEGER REFERENCES users(user_id) ON DELETE CASCADE,
    level_action_type level_action_types NOT NULL,
    level_action_value INTEGER,

    level_action_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX level_actions_ip_idx ON level_actions(level_action_level, level_action_ip, level_action_type);
CREATE INDEX level_actions_user_idx ON level_actions(level_action_level, level_action_user, level_action_type);
CREATE INDEX level_actions_type_idx ON level_actions(level_action_level, level_action_type);

CREATE TABLE comment_actions (
    comment_action_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    comment_action_comment INTEGER NOT NULL REFERENCES comments(comment_id) ON DELETE CASCADE,
    comment_action_ip INET,
    comment_action_user INTEGER REFERENCES users(user_id) ON DELETE CASCADE,
    comment_action_like BOOLEAN NOT NULL DEFAULT false,

    comment_action_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX comment_actions_ip_idx ON comment_actions(comment_action_comment, comment_action_ip);
CREATE INDEX comment_actions_user_idx ON comment_actions(comment_action_comment, comment_action_user);
CREATE INDEX comment_actions_comment_idx ON comment_actions(comment_action_comment);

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

CREATE TYPE action_types AS ENUM('level_update', 'level_reupload', 'level_delete');

CREATE TABLE actions (
    action_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    action_by INTEGER REFERENCES accounts(account_id) ON DELETE SET NULL,
    action_ip INET,
    action_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    action_type action_types NOT NULL,
    action_on INTEGER NOT NULL,
    action_value1 JSONB, -- custom value field
    action_value2 JSONB
);

CREATE INDEX actions_type_ip_idx ON actions(action_ip, action_type);
CREATE INDEX actions_type_on_idx ON actions(action_type, action_on);

CREATE TYPE auth_attempt_types AS ENUM('gjp_check', 'login');

CREATE TABLE auth_attempts (
    attempt_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    attempt_ip INET,
    attempt_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    attempt_type auth_attempt_types NOT NULL,
    attempt_user TEXT NOT NULL,
    attempt_successful BOOLEAN NOT NULL
);

CREATE TABLE reupload_songs (
    reupload_song_id INTEGER GENERATED ALWAYS AS IDENTITY (START WITH 5000000) PRIMARY KEY NOT NULL,
    reupload_song_account_id INTEGER REFERENCES accounts(account_id) ON DELETE SET NULL,
    reupload_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TYPE ban_types AS ENUM('leaderboard', 'creator', 'send', 'comment');

CREATE TABLE bans (
    ban_user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    ban_type ban_types NOT NULL,

    ban_created TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ban_created_by INTEGER NOT NULL REFERENCES accounts(account_id),
    ban_reason TEXT NOT NULL DEFAULT '',

    PRIMARY KEY (ban_user_id, ban_type)
);

CREATE TABLE chests (
    chest_user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    chest_type INTEGER NOT NULL,

    chest_count INTEGER NOT NULL DEFAULT 0,
    chest_time TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    PRIMARY KEY (chest_user_id, chest_type)
);

CREATE INDEX chests_user_idx ON chests(chest_user_id);

CREATE TABLE level_sends (
    send_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    send_level INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    send_ip INET,
    send_account INTEGER NOT NULL REFERENCES accounts(account_id) ON DELETE CASCADE,
    send_difficulty INTEGER NOT NULL,
    send_demon BOOLEAN NOT NULL,
    send_auto BOOLEAN NOT NULL,
    send_stars INTEGER NOT NULL,
    send_rating INTEGER NOT NULL,
    send_reason TEXT,
    send_timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE point_shares (
    -- I would've made (level, user) the primary key, but it gave me a warning
    share_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    share_level INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    share_user INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX point_shares_user_level_idx ON point_shares(share_level, share_user);
CREATE INDEX point_shares_user_idx ON point_shares(share_user);
