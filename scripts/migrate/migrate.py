import argparse
import psycopg
import mysql.connector
import urllib.parse
import datetime
import base64
from psycopg.rows import dict_row

# logging.basicConfig(level=logging.DEBUG, format="%(asctime)s %(levelname)s %(message)s")
# logging.getLogger("psycopg").setLevel(logging.DEBUG)

parser = argparse.ArgumentParser(prog="lychee migrate script")
parser.add_argument("postgresql_url")
parser.add_argument("mysql_url")

args = parser.parse_args()
postgresql_url = args.postgresql_url
mysql_url = args.mysql_url

# the servers were hacked in 2017 and caused two users to be permanently deleted
deleted_users = (2484, 2482)

def connect_mysql_url(url: str):
    parsed = urllib.parse.urlparse(url)
    return mysql.connector.connect(
        host=parsed.hostname,
        port=parsed.port,
        user=parsed.username,
        password=parsed.password,
        database=parsed.path.lstrip("/")
    )

def gj_b64decode(s: str):
    try:
        # some levels had 0xa0 bytes in their descriptions for some reason
        return base64.urlsafe_b64decode(s.encode() + b"==").replace(b"\xa0", b"").decode()
    except Exception as e:
        return s

def map_user(user, system_account):
    """
    isRegistered -> users.user_device_id=NULL
    userID -> users.user_id
    extID -> users.user_device_id if !isRegistered
    userName -> users.user_name
    stars -> users.user_stars
    demons -> users.user_demons
    icon -> users.user_icon
    color1 -> users.user_color1
    color2 -> users.user_color2
    color3 -> users.user_color3
    iconType -> users.user_icon_type
    coins -> users.user_coins
    userCoins -> ❌
    special -> users.user_special
    gameVersion -> users.user_stats_version
    secret -> ❌
    accIcon -> users.user_cube
    accShip -> users.user_ship
    accBall -> users.user_ball
    accBird -> users.user_ufo
    accDart -> users.user_wave
    accRobot -> users.user_robot
    accGlow -> users.user_special=2
    accSwing -> users.user_swing
    accJetpack -> users.user_jetpack
    dinfo -> users.user_demon_info
    sinfo -> users.user_star_info
    pinfo -> ❌
    creatorPoints -> users.user_points
    IP -> users.user_updated_ip
    lastPlayed -> users.user_stats_updated
    diamonds -> users.user_diamonds
    moons -> ❌
    orbs -> ❌
    completedLvls -> ❌
    accSpider -> users.user_spider
    accExplosion -> users.user_explosion
    chest1time -> chests.chest_time WHERE chests.chest_type=1
    chest2time -> chests.chest_time WHERE chests.chest_type=2
    chest1count -> chests.chest_count WHERE chests.chest_type=1
    chest2count -> chests.chest_count WHERE chests.chest_type=2
    isBanned -> bans.ban_type='leaderboard'
    isCreatorBanned bans.ban_type='creator'
    isCommentBanned bans.ban_type='comment'
    banReason -> bans.ban_reason WHERE bans.ban_type='leaderboard'
    """

    if user["isRegistered"]:
        device_id = None
    else:
        device_id = user["extID"]

    if user["accGlow"]:
        special = 2
    else:
        special = user["special"]

    # some users have sinfo = null
    if not user["sinfo"]:
        user["sinfo"] = ""

    last_played = datetime.datetime.fromtimestamp(user["lastPlayed"], datetime.timezone.utc)

    users = [(
        user["userID"], device_id, user["userName"], user["stars"],
        user["demons"], user["icon"], user["color1"], user["color2"],
        user["color3"], user["iconType"], user["coins"], special,
        user["gameVersion"], user["accIcon"], user["accShip"], user["accBall"],
        user["accBird"], user["accDart"], user["accRobot"], user["accSwing"],
        user["accJetpack"], user["dinfo"], user["sinfo"], int(user["creatorPoints"]),
        user["IP"], last_played, user["diamonds"], user["accSpider"],
        user["accExplosion"]
    )]

    chests = []

    # transfer chests over
    if user["chest1count"] != 0:
        chest_time = datetime.datetime.fromtimestamp(user["chest1time"], datetime.timezone.utc)
        chests.append((user["userID"], 1, user["chest1count"], chest_time))

    if user["chest2count"] != 0:
        chest_time = datetime.datetime.fromtimestamp(user["chest2time"], datetime.timezone.utc)
        chests.append((user["userID"], 2, user["chest2count"], chest_time))

    bans = []

    # transfer bans
    if user["isBanned"]:
        bans.append((user["userID"], 'leaderboard', system_account, user["banReason"]))

    if user["isCommentBanned"]:
        bans.append((user["userID"], 'comment', system_account, 'ban migrated from gmdprivateserver'))

    if user["isCreatorBanned"]:
        bans.append((user["userID"], 'creator', system_account, 'ban migrated from gmdprivateserver'))

    return users, chests, bans

def create_reupload_user(mconn: mysql.connector.MySQLConnection, pconn: psycopg.Connection):
    with mconn.cursor(dictionary=True) as cur:
        cur.execute("SELECT * FROM accounts WHERE userName='Reupload';")
        reupload_acc = cur.fetchone()
        reupload_acc_id = reupload_acc["accountID"]

        cur.execute("SELECT * FROM users WHERE extID='%s' LIMIT 1;", (reupload_acc_id,))
        reupload_user = cur.fetchone()
        reupload_user_id = reupload_user['userID']

    with pconn.transaction():
        with pconn.cursor() as cur:
            cur.execute(t"SELECT 1 FROM accounts WHERE account_id={reupload_acc_id}")
            if cur.fetchone():
                return reupload_user_id, reupload_acc_id

            cur.execute(t"""INSERT INTO accounts
                    (account_id, account_name, account_password, account_gjp2, account_email)
                OVERRIDING SYSTEM VALUE
                VALUES
                    ({reupload_acc_id}, 'Reupload', '', '', '')""")

            cur.execute(t"""INSERT INTO users
                    (user_id, user_name, user_system)
                OVERRIDING SYSTEM VALUE
                VALUES
                    ({reupload_user_id}, 'Reupload', TRUE)""")

    return reupload_user_id, reupload_acc_id

def copy_user_data(pconn: psycopg.Connection, users, chests, bans):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY users (
                user_id, user_device_id, user_name, user_stars,
                user_demons, user_icon, user_color1, user_color2,
                user_color3, user_icon_type, user_coins, user_special,
                user_stats_version, user_cube, user_ship, user_ball,
                user_ufo, user_wave, user_robot, user_swing,
                user_jetpack, user_demon_info, user_star_info, user_points,
                user_updated_ip, user_stats_updated, user_diamonds, user_spider,
                user_explosion
            ) FROM STDIN""") as copy:
                for row in users:
                    copy.write_row(row)

            with curr.copy("""COPY chests
                (chest_user_id, chest_type, chest_count, chest_time)
            FROM STDIN""") as copy:
                for row in chests:
                    copy.write_row(row)

            with curr.copy("""COPY bans
                (ban_user_id, ban_type, ban_created_by, ban_reason)
            FROM STDIN""") as copy:
                for row in bans:
                    copy.write_row(row)

def translate_user_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_user, reupload_id):
    translated_users = 0

    users = []
    chests = []
    bans = []

    print("fetching users")

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM users")
        for user in mysql_cursor:
            # skip reupload
            if user["userID"] == reupload_user:
                continue

            nuser, nchests, nbans = map_user(user, reupload_id)
            users.extend(nuser)
            chests.extend(nchests)
            bans.extend(nbans)

            translated_users += 1

    print(f"copying {translated_users} users")
    copy_user_data(pconn, users, chests, bans)
    return translated_users

def map_account(account, system_account):
    """
    userName -> accounts.account_name
    password -> accounts.account_password
    gjp2 -> accounts.account_gjp2
    email -> accounts.account_email
    accountID -> accounts.account_id
    isAdmin -> accounts.account_permission_level=2
    isHeadAdmin -> accounts.account_permission_level=1
    isListMod -> ❌
    helperBanned -> bans.ban_type='send'
    shadowBanned -> ❌
    mS -> accounts.account_message_status
    frS -> accounts.account_friend_status
    cS -> accounts.account_comment_status
    legacyAccToken -> accounts.account_legacy_token
    legacyAccGJP2 -> accounts.account_legacy_gjp2
    youtubeurl -> accounts.account_youtube
    twitter -> accounts.account_twitter
    twitch -> accounts.account_twitch
    salt -> ❌
    registerDate -> accounts.account_registration
    friendsCount -> ❌
    discordID -> ❌
    discordLinkReq -> ❌
    isActive -> !accounts.account_disabled
    ip -> accounts.account_last_ip
    passwordResetKey -> accounts.account_reset_key
    passwordResetTime -> accounts.account_reset_time

    userID -> accounts.account_user_id (added from join)
    """

    accounts = []
    bans = []

    permission_level = 0
    if account["isHeadAdmin"]:
        permission_level = 2
    elif account["isAdmin"]:
        permission_level = 1

    account_register = datetime.datetime.fromtimestamp(account["registerDate"], datetime.timezone.utc)

    if account["passwordResetTime"] != 0:
        account_reset_time = datetime.datetime.fromtimestamp(account["passwordResetTime"], datetime.timezone.utc)
        account_reset_key = account["passwordResetKey"]
    else:
        account_reset_time = None
        account_reset_key = None

    if not account["ip"]:
        ip_addr = None
    else:
        ip_addr = account["ip"]

    account_disabled = not account["isActive"]

    accounts.append((
        account["userName"], account["password"], account["gjp2"],
        account["email"], account["accountID"], permission_level,
        account["mS"], account["frS"], account["cS"],
        account["legacyAccToken"], account["legacyAccGJP2"], account["youtubeurl"],
        account["twitter"], account["twitch"], account_register,
        account_disabled, ip_addr, account_reset_key,
        account_reset_time, account["userID"], str(account["accountID"])
    ))

    if account["helperBanned"]:
        bans.append((account["userID"], 'send', system_account, 'ban migrated from gmdprivateserver'))

    return accounts, bans

def map_session(session):
    """
    loginId -> ❌
    accountID -> session_account_id
    ip -> session_ip
    sessionStart -> session_creation
    """
    session_time = datetime.datetime.fromtimestamp(session["sessionStart"], datetime.timezone.utc)
    return (session["accountID"], session["ip"], session_time)

def map_token(token):
    """
    authid -> ❌
    accountid -> token_account_id
    authkey -> token_key
    created -> token_creation
    ip -> token_origin_ip
    """
    token_time = datetime.datetime.fromtimestamp(token["created"], datetime.timezone.utc)
    return (token["accountid"], token["authkey"], token_time, token["ip"])

def copy_account_data(pconn: psycopg.Connection, accounts, bans, sessions, tokens):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY accounts (
                account_name, account_password, account_gjp2,
                account_email, account_id, account_permission_level,
                account_message_status, account_friend_status, account_comment_status,
                account_legacy_token, account_legacy_gjp2, account_youtube,
                account_twitter, account_twitch, account_registration,
                account_disabled, account_last_ip, account_reset_key,
                account_reset_time, account_user_id, account_backup_filename
            ) FROM STDIN""") as copy:
                for row in accounts:
                    copy.write_row(row)

            with curr.copy("""COPY bans
                (ban_user_id, ban_type, ban_created_by, ban_reason)
            FROM STDIN""") as copy:
                for row in bans:
                    copy.write_row(row)

            with curr.copy("""COPY sessions
                (session_account_id, session_ip, session_creation)
            FROM STDIN""") as copy:
                for row in sessions:
                    copy.write_row(row)

            with curr.copy("""COPY tokens
                (token_account_id, token_key, token_creation, token_origin_ip)
            FROM STDIN""") as copy:
                for row in tokens:
                    copy.write_row(row)

def translate_account_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_acc):
    translated_accounts = 0
    translated_sessions = 0
    translated_tokens = 0

    accounts = []
    bans = []
    sessions = []
    tokens = []

    known_accounts = set()

    print("fetching accounts")

    with mconn.cursor(dictionary=True) as mysql_cursor:
        user_lookup = {}

        # interestingly, while the join from user extID -> account is really slow, we can just make a hashmap faster
        mysql_cursor.execute("SELECT userID, extID from users WHERE isRegistered=1")
        for user in mysql_cursor:
            user_lookup[user["extID"]] = user["userID"]

        mysql_cursor.execute("SELECT * FROM accounts")
        for account in mysql_cursor:
            known_accounts.add(account["accountID"])

            # skip reupload
            if account["accountID"] == reupload_id:
                continue

            if str(account["accountID"]) in user_lookup:
                account["userID"] = user_lookup[str(account["accountID"])]
            else:
                account["userID"] = None

            naccounts, nbans = map_account(account, reupload_acc)
            accounts.extend(naccounts)
            bans.extend(nbans)

            translated_accounts += 1

        mysql_cursor.execute("SELECT * FROM accSessions")
        for session in mysql_cursor:
            if session["accountID"] not in known_accounts:
                continue

            sessions.append(map_session(session))
            translated_sessions += 1

        mysql_cursor.execute("SELECT * FROM auth")
        for token in mysql_cursor:
            if token["accountid"] not in known_accounts:
                continue

            tokens.append(map_token(token))
            translated_tokens += 1

    print(f"copying {translated_accounts} accounts, {translated_sessions} sessions, {translated_tokens} tokens")
    copy_account_data(pconn, accounts, bans, sessions, tokens)
    return translated_accounts

def map_song(song, is_reupload, system_acc):
    """
    ID -> songs.song_id
    name -> songs.song_title
    authorID -> songs.song_artist_id
    authorName -> songs.song_artist_name
    size -> songs.song_size
    download -> songs.song_download
    hash -> ❌
    isDisabled -> ❌
    levelsCount -> ❌
    reuploadTime -> reupload_songs.reupload_timestamp
    """
    songs = []
    reupload_songs = []

    songs.append((
        song["ID"], song["name"], song["authorID"],
        song["authorName"], song["size"], song["download"],
    ))

    if is_reupload:
        reupload_time = datetime.datetime.fromtimestamp(song["reuploadTime"], datetime.timezone.utc)
        reupload_songs.append((song["ID"], None, reupload_time))

    return songs, reupload_songs

def copy_song_data(pconn: psycopg.Connection, songs, reupload_songs):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY songs (
                song_id, song_title, song_artist_id,
                song_artist_name, song_size, song_download
            ) FROM STDIN""") as copy:
                for row in songs:
                    copy.write_row(row)

            with curr.copy("""COPY reupload_songs
                (reupload_song_id, reupload_song_account_id, reupload_timestamp)
            FROM STDIN""") as copy:
                for row in reupload_songs:
                    copy.write_row(row)

def translate_song_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_acc):
    songs = []
    reupload_songs = []

    translated_songs = 0

    print("fetching songs")
    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM songs")
        for song in mysql_cursor:
            nsongs, nreupload = map_song(song, False, reupload_acc)
            songs.extend(nsongs)
            reupload_songs.extend(nreupload)
            translated_songs += 1

        mysql_cursor.execute("SELECT * FROM reuploadSongs")
        for song in mysql_cursor:
            nsongs, nreupload = map_song(song, True, reupload_acc)
            songs.extend(nsongs)
            reupload_songs.extend(nreupload)
            translated_songs += 1

    print(f"copying {translated_songs} songs")
    copy_song_data(pconn, songs, reupload_songs)
    return translated_songs

def map_level(level, system_acc):
    """
    gameVersion -> levels.level_game_version
    binaryVersion -> ❌
    userName -> ❌
    levelID -> levels.level_id
    levelName -> levels.level_name
    levelDesc -> levels.level_description
    levelVersion -> levels.level_version
    levelLength -> levels.level_length
    audioTrack -> levels.level_audio_track
    auto -> levels.level_auto
    password -> levels.level_password
    original -> levels.level_original
    twoPlayer -> levels.level_two_player
    songID -> levels.level_song_id
    songIDs -> ❌
    sfxIDs -> ❌
    objects -> levels.level_object_count
    coins -> ❌
    requestedStars -> ❌
    extraString -> levels.level_capacity_string
    levelString -> levels.level_data_filename={id}
    levelInfo -> levels.level_replay
    secret -> ❌
    starDifficulty -> levels.level_difficulty
    downloads -> levels.level_downloads
    likes -> levels.level_likes
    starDemon -> level.level_difficulty_demon
    starAuto -> levels.level_difficulty_auto
    starStars -> levels.level_stars
    uploadDate -> levels.level_upload_date
    updateDate -> levels.level_update_date
    rateDate -> levels.level_rate_date
    starCoins -> ❌
    starFeatured -> levels.level_rating=1
    starHall -> ❌
    starEpic -> levels.level_rating=2
    starDemonDiff -> ❌
    userID -> levels.level_author_id
    extID -> ❌
    unlisted -> levels.level_unlisted
    originalReup -> actions.action_value_1, actions.action_on={level_id}, actions.action_type='level_reupload'
    hostname -> levels.level_upload_ip
    isCPShared -> ❌
    isDeleted -> ❌
    isLDM -> ❌
    unlisted2 -> ❌
    wt -> ❌
    wt2 -> ❌
    ts -> ❌
    settingsString -> ❌
    giveNoCP -> levels.level_disable_points
    """
    actions = []
    levels = []

    level_rating = 0
    if level["starEpic"]:
        level_rating = 2
    elif level["starFeatured"]:
        level_rating = 1

    level_filename = str(level["levelID"])

    description = gj_b64decode(level["levelDesc"])

    upload_date = datetime.datetime.fromtimestamp(level["uploadDate"], datetime.timezone.utc)
    update_date = datetime.datetime.fromtimestamp(level["updateDate"], datetime.timezone.utc)

    rate_date = None
    if level["rateDate"] != 0:
        rate_date = datetime.datetime.fromtimestamp(level["rateDate"], datetime.timezone.utc)

    levels.append((
        level["gameVersion"], level["levelID"], level["levelName"],
        description, level["levelVersion"], level["levelLength"],
        level["audioTrack"], level["auto"], level["password"],
        level["original"], level["twoPlayer"], level["songID"],
        level["objects"], level["extraString"], level_filename,
        level["levelInfo"], level["starDifficulty"]//10, level["downloads"],
        level["likes"], level["starDemon"], level["starAuto"],
        level["starStars"], upload_date, update_date,
        rate_date, level_rating, level["userID"],
        level["unlisted"], level["hostname"], level["giveNoCP"]
    ))

    if level["originalReup"]:
        actions.append((system_acc, 'level_reupload', level["levelID"], level["originalReup"]))

    return levels, actions

def copy_level_data(pconn: psycopg.Connection, levels, actions):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY levels (
                level_game_version, level_id, level_name,
                level_description, level_version, level_length,
                level_audio_track, level_auto, level_password,
                level_original, level_two_player, level_song_id,
                level_object_count, level_capacity_string, level_data_filename,
                level_replay, level_difficulty, level_downloads,
                level_likes, level_difficulty_demon, level_difficulty_auto,
                level_stars, level_upload_date, level_update_date,
                level_rate_date, level_rating, level_author_id,
                level_unlisted, level_upload_ip, level_disable_points
            ) FROM STDIN""") as copy:
                for row in levels:
                    copy.write_row(row)

            with curr.copy("""COPY actions
                (action_by, action_type, action_on, action_value1)
            FROM STDIN""") as copy:
                for row in actions:
                    copy.write_row(row)


def translate_level_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_acc, reupload_user):
    levels = []
    actions = []

    translated_levels = 0

    print("fetching levels")

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM levels")
        for level in mysql_cursor:
            # manual fix for orphaned levels (their users were deleted)
            if level["userID"] in deleted_users:
                level["userID"] = reupload_user

            nlevels, nactions = map_level(level, reupload_acc)
            levels.extend(nlevels)
            actions.extend(nactions)

            translated_levels += 1

    print(f"copying {translated_levels} levels")
    copy_level_data(pconn, levels, actions)
    return translated_levels

def map_comment(comment):
    """
    userID -> comments.comment_author_id
    userName -> ❌
    comment -> comments.comment_body
    secret -> ❌
    levelID -> comments.comment_level_id
    commentID -> comments.comment_id
    timestamp -> comments.comment_timestamp
    likes -> comments.comment_likes
    percent -> comments.comment_percent
    isSpam -> comments.comment_hidden
    """

    body = gj_b64decode(comment["comment"])
    timestamp = datetime.datetime.fromtimestamp(comment["timestamp"], datetime.timezone.utc)
    return (
        comment["userID"], body, comment["levelID"],
        comment["commentID"], timestamp, comment["likes"],
        comment["percent"], comment["isSpam"]
    )

def copy_comment_data(pconn: psycopg.Connection, comments):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY comments (
                comment_author_id, comment_body, comment_level_id,
                comment_id, comment_timestamp, comment_likes,
                comment_percent, comment_hidden
            ) FROM STDIN""") as copy:
                for row in comments:
                    copy.write_row(row)

def translate_comment_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, system_user):
    comments = []

    translated_comments = 0
    orphaned_comments = 0

    print("fetching comments")

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT levelID FROM levels")
        levels_list = {row["levelID"] for row in mysql_cursor}

        mysql_cursor.execute("SELECT * FROM comments")
        for comment in mysql_cursor:
            # skip over deleted levels
            if not comment["levelID"] in levels_list:
                orphaned_comments += 1
                continue

            if comment["userID"] in deleted_users:
                comment["userID"] = system_user

            comments.append(map_comment(comment))

            translated_comments += 1

    print(f"copying {translated_comments} comments (skipped {orphaned_comments} orphaned comments)")
    copy_comment_data(pconn, comments)
    return translated_comments

def map_action_like(like):
    """
    id -> ❌
    itemID -> if type=1: level_actions.level_action_level, if type=2: comment_actions.comment_action_comment
    type -> ❌
    ip -> level_action_ip
    uploadDate -> level_action_timestamp

    level_actions_type = 'like'
    """

    value = 0
    if like["type"] == 2:
        value = bool(like["isLike"])

        return (like["itemID"], like["unencodedIp"], like["uploadDate"], value)
    else:
        if like["isLike"]:
            value = 1
        else:
            value = -1

        return (like["itemID"], like["unencodedIp"], like["uploadDate"], value, 'like')

def map_action_download(download):
    return (download["levelID"], download["unencodedIp"], download["uploadDate"], None, 'download')

def map_action_report(report):
    return (report["ID"], report["unencodedIp"], None, None, 'report')

def map_level_action(action):
    timestamp = datetime.datetime.fromtimestamp(action["timestamp"], datetime.timezone.utc)
    net = action["value2"].split(",")[0] # someone had an ip that was incompatible with psql inet

    if action["type"] == 4:
        return (int(action["value"]), net, timestamp, False) # we don't know
    else:
        action_type = 'like'
        value = 0
        if action["type"] == 7:
            action_type = "download"
            value = 1
        return (int(action["value"]), net, timestamp, value, action_type)

def copy_action_data(pconn: psycopg.Connection, level_actions, comment_actions):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY level_actions (
                level_action_level, level_action_ip, level_action_timestamp,
                level_action_value, level_action_type
            ) FROM STDIN""") as copy:
                for row in level_actions:
                    copy.write_row(row)

            with curr.copy("""COPY comment_actions (
                comment_action_comment, comment_action_ip,
                comment_action_timestamp, comment_action_like
            ) FROM STDIN""") as copy:
                for row in comment_actions:
                    copy.write_row(row)

def translate_level_actions_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection):
    # in this one, we handle actions_likes, actions_downloads and reports as well as action types 3, 4, 7

    print("fetching actions")

    level_actions = []
    comment_actions = []

    translated_actions = 0
    orphaned_actions = 0

    # we excluded some comments previously, so we have to skip them now too
    with pconn.cursor() as pcursor:
        pcursor.execute("SELECT comment_id FROM comments")
        comments_list = {row["comment_id"] for row in pcursor}

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT levelID FROM levels")
        levels_list = {row["levelID"] for row in mysql_cursor}

        mysql_cursor.execute("SELECT *, INET6_NTOA(ip) as unencodedIp FROM actions_likes")
        for like in mysql_cursor:
            # skip over actions on deleted items
            action = map_action_like(like)
            if like["type"] == 1:
                if action[0] not in levels_list:
                    orphaned_actions += 1
                    continue
                level_actions.append(action)
            elif like["type"] == 2:
                if action[0] not in comments_list:
                    orphaned_actions += 1
                    continue

                comment_actions.append(action)
            else:
                print(f"unknown like type {like}")
                orphaned_actions += 1
                continue

            translated_actions += 1

        mysql_cursor.execute("SELECT *, INET6_NTOA(ip) as unencodedIp FROM actions_downloads")
        for download in mysql_cursor:
            action = map_action_download(download)
            if action[0] not in levels_list:
                orphaned_actions += 1
                continue
            level_actions.append(action)

            translated_actions += 1

        mysql_cursor.execute("SELECT *, INET6_NTOA(hostname) as unencodedIp FROM reports")
        for report in mysql_cursor:
            action = map_action_report(report)
            if action[0] not in levels_list:
                orphaned_actions += 1
                continue
            level_actions.append(action)

            translated_actions += 1

        # 3 = like level, 4 = like comment, 7 = download level
        mysql_cursor.execute("SELECT * FROM actions WHERE type IN (3, 4, 7)")
        for action in mysql_cursor:
            maction = map_level_action(action)
            if action["type"] in (3, 7):
                if maction[0] not in levels_list:
                    orphaned_actions += 1
                    continue
                level_actions.append(maction)
            elif action["type"] == 4:
                if maction[0] not in comments_list:
                    orphaned_actions += 1
                    continue
                comment_actions.append(maction)

            translated_actions += 1

    print(f"copying {translated_actions} actions (skipped {orphaned_actions} orphaned actions)")
    copy_action_data(pconn, level_actions, comment_actions)
    return translated_actions

def map_suggest(suggest):
    """
    ID -> ❌
    suggestBy -> send_account
    suggestLevelId -> send_level
    suggestDifficulty -> send_difficulty/10
    suggestStars -> send_stars
    suggestFeatured -> send_rating=1
    suggestAuto -> send_auto
    suggestDemon -> send_demon
    timestamp -> send_timestamp
    """

    timestamp = datetime.datetime.fromtimestamp(suggest["timestamp"], datetime.timezone.utc)

    return (
        suggest["suggestBy"], suggest["suggestLevelId"], suggest["suggestDifficulty"]//10,
        suggest["suggestStars"], suggest["suggestFeatured"], suggest["suggestAuto"],
        suggest["suggestDemon"], timestamp
    )

def copy_suggest_data(pconn: psycopg.Connection, sends):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY level_sends (
                send_account, send_level, send_difficulty,
                send_stars, send_rating, send_auto,
                send_demon, send_timestamp
            ) FROM STDIN""") as copy:
                for row in sends:
                    copy.write_row(row)

def translate_sends(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection):
    print("fetching sends")

    sends = []
    translated_sends = 0
    skipped_sends = 0

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT levelID FROM levels")
        levels_list = {row["levelID"] for row in mysql_cursor}

        mysql_cursor.execute("SELECT * FROM suggest")
        for suggest in mysql_cursor:
            if not suggest["suggestLevelId"] in levels_list:
                skipped_sends += 1
                continue

            sends.append(map_suggest(suggest))
            translated_sends += 1

    print(f"copying {translated_sends} sends (skipped {skipped_sends} orphaned sends)")
    copy_suggest_data(pconn, sends)
    return translated_sends

def map_share(share):
    """
    shareID -> ❌
    levelID -> share_level
    userID -> share_user
    """
    return (share["levelID"], share["userID"])

def copy_share_data(pconn: psycopg.Connection, shares):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY point_shares (
                share_level, share_user
            ) FROM STDIN""") as copy:
                for row in shares:
                    copy.write_row(row)

def translate_shares(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection):
    print("fetching point shares")

    shares = []
    translated_shares = 0
    skipped_shares = 0

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT levelID FROM levels")
        levels_list = {row["levelID"] for row in mysql_cursor}

        mysql_cursor.execute("SELECT * FROM cpshares")
        for share in mysql_cursor:
            if not share["levelID"] in levels_list:
                skipped_shares += 1
                continue
            if not share["userID"]:
                skipped_shares += 1
                continue

            shares.append(map_share(share))
            translated_shares += 1

    print(f"copying {translated_shares} shares (skipped {skipped_shares} orphaned shares)")
    copy_share_data(pconn, shares)
    return translated_shares

def map_pack(pack):
    """
    ID -> pack_id
    name -> pack_name
    levels -> pack_levels
    stars -> pack_stars
    coins -> pack_coins
    difficulty -> pack_difficulty
    rgbcolors -> pack_text_color
    colors2 -> pack_bar_color if colors2 != 'none' else rgbcolors
    """
    colors2 = pack["colors2"]
    if colors2 == "none" or colors2 == "":
        colors2 = pack["rgbcolors"]

    return (
        pack["ID"], pack["name"], pack["levels"],
        pack["stars"], pack["coins"], pack["difficulty"],
        pack["rgbcolors"], colors2
    )

def copy_pack_data(pconn: psycopg.Connection, packs):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY map_packs (
                pack_id, pack_name, pack_levels,
                pack_stars, pack_coins, pack_difficulty,
                pack_text_color, pack_bar_color
            ) FROM STDIN""") as copy:
                for row in packs:
                    copy.write_row(row)


def translate_map_packs(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection):
    print("fetching map packs")

    packs = []
    translated_packs = 0

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM mappacks")
        for pack in mysql_cursor:
            packs.append(map_pack(pack))
            translated_packs += 1

    print(f"copying {translated_packs} map packs")
    copy_pack_data(pconn, packs)
    return translated_packs

def clear_tables(pconn: psycopg.Connection):
    with pconn.transaction():
        with pconn.cursor() as cur:
            cur.execute("""TRUNCATE TABLE
                sessions, accounts, reupload_songs, songs, comments, bans, chests,
                users, levels, tokens, actions, user_stat_gains, level_actions,
                comment_actions, level_sends, point_shares, map_packs;
            """)

with psycopg.connect(postgresql_url, row_factory=dict_row) as pconn:
    with connect_mysql_url(mysql_url) as mconn:
        print("clearing old data")
        clear_tables(pconn)

        reupload_user, reupload_id = create_reupload_user(mconn, pconn)
        print(f"created reupload account at id {reupload_id}")

        translate_user_data(pconn, mconn, reupload_user, reupload_id)
        translate_account_data(pconn, mconn, reupload_id)
        translate_song_data(pconn, mconn, reupload_id)
        translate_level_data(pconn, mconn, reupload_id, reupload_user)
        translate_sends(pconn, mconn)
        translate_comment_data(pconn, mconn, reupload_user)
        translate_shares(pconn, mconn)
        translate_map_packs(pconn, mconn)
        translate_level_actions_data(pconn, mconn)

print(f"done! ❤️")
