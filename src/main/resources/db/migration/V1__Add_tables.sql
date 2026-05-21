CREATE EXTENSION IF NOT EXISTS citext;

CREATE TABLE songs (
    song_id INTEGER PRIMARY KEY NOT NULL,
    title TEXT NOT NULL,
    video TEXT,
    size DECIMAL(10, 2) NOT NULL,
    download TEXT NOT NULL,
    artist_id INTEGER NOT NULL,
    artist_name TEXT NOT NULL,
    artist_youtube TEXT,
    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ingame_song_source INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE users (
    user_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    device_id TEXT,
    name TEXT NOT NULL,

    stars INTEGER NOT NULL DEFAULT 0,
    stars_max INTEGER NOT NULL DEFAULT 0,
    diamonds INTEGER NOT NULL DEFAULT 0,
    demons INTEGER NOT NULL DEFAULT 0,
    coins INTEGER NOT NULL DEFAULT 0,
    points INTEGER NOT NULL DEFAULT 0,
    icon INTEGER NOT NULL DEFAULT 0,
    color1 INTEGER NOT NULL DEFAULT 0,
    color2 INTEGER NOT NULL DEFAULT 0,
    color3 INTEGER NOT NULL DEFAULT 0,
    icon_type INTEGER NOT NULL DEFAULT 0,
    special INTEGER NOT NULL DEFAULT 0,
    star_info TEXT NOT NULL DEFAULT '',
    demon_info TEXT NOT NULL DEFAULT '',

    stats_version INTEGER NOT NULL DEFAULT 0,
    stats_ip INET,

    cube INTEGER NOT NULL DEFAULT 0,
    ship INTEGER NOT NULL DEFAULT 0,
    ball INTEGER NOT NULL DEFAULT 0,
    ufo INTEGER NOT NULL DEFAULT 0,
    wave INTEGER NOT NULL DEFAULT 0,
    robot INTEGER NOT NULL DEFAULT 0,
    spider INTEGER NOT NULL DEFAULT 0,
    swing INTEGER NOT NULL DEFAULT 0,
    jetpack INTEGER NOT NULL DEFAULT 0,
    explosion INTEGER NOT NULL DEFAULT 0,

    system BOOLEAN NOT NULL DEFAULT FALSE,

    created TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    stats_updated TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX users_device_id_idx ON users(device_id);

CREATE INDEX users_stars_order_idx ON users(stars DESC, stats_updated);
CREATE INDEX users_points_order_idx ON users(points DESC, stats_updated);

CREATE TABLE user_stat_gains (
    stat_gain_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,

    user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    ip INET,
    stars INTEGER NOT NULL,
    demons INTEGER NOT NULL,
    coins INTEGER NOT NULL,
    stars_max INTEGER NOT NULL DEFAULT 0,
    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX user_stat_gains_timestamp_idx ON user_stat_gains(timestamp DESC);
CREATE INDEX user_stat_gains_user_idx ON user_stat_gains(user_id DESC);

CREATE TABLE accounts (
    account_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    name CITEXT UNIQUE NOT NULL,
    password TEXT NOT NULL,
    gjp2 TEXT,
    email TEXT NOT NULL,
    permission_level INTEGER NOT NULL DEFAULT 0,
    was_mod BOOLEAN NOT NULL DEFAULT FALSE,
    backup_filename TEXT,
    last_ip INET,
    reset_key TEXT,
    reset_time TIMESTAMP WITH TIME ZONE,
    youtube TEXT DEFAULT '',
    twitch TEXT DEFAULT '',
    twitter TEXT DEFAULT '',
    legacy_token TEXT,
    legacy_gjp2 TEXT,
    message_status INTEGER NOT NULL DEFAULT 0,
    friend_status INTEGER NOT NULL DEFAULT 0,
    comment_status INTEGER NOT NULL DEFAULT 0,
    activation_key TEXT,
    activation_time TIMESTAMP WITH TIME ZONE,
    activated BOOLEAN NOT NULL DEFAULT FALSE,

    user_id INTEGER UNIQUE REFERENCES users(user_id) ON DELETE SET NULL,
    registration TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE sessions (
    session_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    ip INET NOT NULL,
    account_id INTEGER NOT NULL REFERENCES accounts(account_id) ON DELETE CASCADE,
    creation TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX sessions_account_idx ON sessions(account_id, ip);

CREATE TABLE tokens (
    token_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    key TEXT UNIQUE NOT NULL,
    account_id INTEGER NOT NULL REFERENCES accounts(account_id) ON DELETE CASCADE,
    creation TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    origin_ip INET NOT NULL,
    origin_device TEXT
);

CREATE INDEX tokens_account_idx ON tokens(account_id);

CREATE TABLE levels (
    level_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    author_id INTEGER NOT NULL REFERENCES users(user_id),
    difficulty INTEGER NOT NULL DEFAULT 0,
    difficulty_auto BOOLEAN NOT NULL DEFAULT FALSE,
    difficulty_demon BOOLEAN NOT NULL DEFAULT FALSE,
    downloads INTEGER NOT NULL DEFAULT 0,
    likes INTEGER NOT NULL DEFAULT 0,
    stars INTEGER NOT NULL DEFAULT 0,
    rating INTEGER NOT NULL DEFAULT 0,
    rate_date TIMESTAMP WITH TIME ZONE,
    unlisted BOOLEAN NOT NULL DEFAULT FALSE,
    given_points INTEGER NOT NULL DEFAULT 0,
    disable_points BOOLEAN NOT NULL DEFAULT FALSE,
    soft_deleted TIMESTAMP WITH TIME ZONE,

    reupload BOOLEAN NOT NULL DEFAULT FALSE,
    last_sent TIMESTAMP WITH TIME ZONE,
    last_reported TIMESTAMP WITH TIME ZONE,

    upload_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE level_data (
    data_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    level_id INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    abandoned_since TIMESTAMP WITH TIME ZONE,

    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    data_filename TEXT NOT NULL,
    data_hash TEXT,
    version INTEGER NOT NULL DEFAULT 1,
    replay TEXT,
    password INTEGER NOT NULL DEFAULT 0,
    original INTEGER NOT NULL DEFAULT 0,
    two_player BOOLEAN NOT NULL,
    auto BOOLEAN NOT NULL,
    song_id INTEGER NOT NULL,
    capacity_string TEXT,
    object_count INTEGER NOT NULL,
    audio_track INTEGER NOT NULL,
    game_version INTEGER NOT NULL,
    length INTEGER NOT NULL
);

CREATE UNIQUE INDEX level_data_not_abandoned_idx ON level_data(level_id)
    WHERE abandoned_since IS NULL;

CREATE TABLE comments (
    comment_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    level_id INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    author_id INTEGER NOT NULL REFERENCES users(user_id),
    body TEXT NOT NULL,
    likes INTEGER NOT NULL DEFAULT 0,
    hidden BOOLEAN NOT NULL DEFAULT FALSE,
    percent INTEGER NOT NULL DEFAULT 0,
    ip INET,

    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX comments_level_idx ON comments(level_id);

CREATE TYPE level_action_types AS ENUM('like', 'download', 'stars', 'difficulty', 'report');

CREATE TABLE level_actions (
    level_action_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    level_id INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    ip INET,
    user_id INTEGER REFERENCES users(user_id) ON DELETE SET NULL,
    type level_action_types NOT NULL,
    value INTEGER,

    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX level_actions_ip_idx ON level_actions(level_id, ip, type);
CREATE INDEX level_actions_user_idx ON level_actions(level_id, user_id, type);
CREATE INDEX level_actions_type_idx ON level_actions(level_id, type);

CREATE TABLE comment_actions (
    action_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    comment_id BIGINT NOT NULL REFERENCES comments(comment_id) ON DELETE CASCADE,
    ip INET,
    user_id INTEGER REFERENCES users(user_id) ON DELETE CASCADE,
    is_like BOOLEAN NOT NULL DEFAULT false,

    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX comment_actions_ip_idx ON comment_actions(comment_id, ip);
CREATE INDEX comment_actions_user_idx ON comment_actions(comment_id, user_id);
CREATE INDEX comment_actions_comment_idx ON comment_actions(comment_id);

CREATE TABLE map_packs (
    pack_id INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    levels TEXT NOT NULL,
    stars INTEGER NOT NULL,
    coins INTEGER NOT NULL,
    difficulty INTEGER NOT NULL,
    text_color INTEGER NOT NULL,
    bar_color INTEGER NOT NULL,
    added TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX map_packs_order_idx ON map_packs(stars ASC, added ASC);

CREATE TYPE action_types AS ENUM(
    'level_rate',
    'level_update',
    'level_upload',
    'level_edit',
    'level_publicity',
    'legacy_pack_edit',
    'pack_create',
    'pack_edit',
    'level_reupload',
    'level_delete',
    'comment_delete',
    'comment_bulk_manage',
    'legacy_level_account',
    'legacy_share_points',
    'clear_shared_points',
    'share_points',
    'create_ban',
    'remove_ban',
    'song_reupload',
    'song_edit',
    'account_edit'
);

CREATE TABLE actions (
    action_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    by_account INTEGER REFERENCES accounts(account_id) ON DELETE SET NULL,
    by_user INTEGER REFERENCES users(user_id) ON DELETE SET NULL,
    ip INET,
    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    type action_types NOT NULL,
    on_id INTEGER NOT NULL,
    value1 JSONB, -- custom value field
    value2 JSONB
);

CREATE INDEX actions_type_ip_idx ON actions(ip, type);
CREATE INDEX actions_type_on_idx ON actions(type, on_id);

CREATE TABLE tasks (
    name TEXT PRIMARY KEY NOT NULL,
    last_executed TIMESTAMP WITH TIME ZONE,
    next_execution TIMESTAMP WITH TIME ZONE
);

CREATE TABLE auth_attempts (
    auth_attempt_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    ip INET,
    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    successful BOOLEAN NOT NULL,
    username CITEXT NOT NULL
);

CREATE TABLE reupload_songs (
    reupload_song_id INTEGER GENERATED ALWAYS AS IDENTITY (START WITH 5000000) PRIMARY KEY NOT NULL
);

CREATE TYPE ban_types AS ENUM('leaderboard', 'creator', 'send', 'comment');

CREATE TABLE bans (
    user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    type ban_types NOT NULL,

    created TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reason TEXT,

    PRIMARY KEY (user_id, type)
);

CREATE TABLE chests (
    user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    type INTEGER NOT NULL,

    count INTEGER NOT NULL DEFAULT 0,
    time TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    PRIMARY KEY (user_id, type)
);

CREATE INDEX chests_user_idx ON chests(user_id);

CREATE TABLE level_sends (
    send_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    level_id INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    ip INET,
    account_id INTEGER NOT NULL REFERENCES accounts(account_id) ON DELETE CASCADE,
    difficulty INTEGER NOT NULL,
    demon BOOLEAN NOT NULL,
    auto BOOLEAN NOT NULL,
    stars INTEGER NOT NULL,
    rating INTEGER NOT NULL,
    reason TEXT,
    timestamp TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE point_shares (
    -- I would've made (level, user) the primary key, but it gave me a warning
    share_id uuid DEFAULT uuidv7() PRIMARY KEY NOT NULL,
    level_id INTEGER NOT NULL REFERENCES levels(level_id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(user_id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX point_shares_user_level_idx ON point_shares(level_id, user_id);
CREATE INDEX point_shares_user_idx ON point_shares(user_id);
