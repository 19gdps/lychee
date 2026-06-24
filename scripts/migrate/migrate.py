import argparse
import psycopg
import mysql.connector
import urllib.parse
import datetime
import base64
from psycopg.rows import dict_row
from psycopg.types.json import Jsonb
from collections import defaultdict

# logging.basicConfig(level=logging.DEBUG, format="%(asctime)s %(levelname)s %(message)s")
# logging.getLogger("psycopg").setLevel(logging.DEBUG)

parser = argparse.ArgumentParser(prog="lychee migrate script")
parser.add_argument("postgresql_url")
parser.add_argument("mysql_url")
parser.add_argument("-o", "--owner", help="Account ID to be granted owner permissions", type=int)

args = parser.parse_args()
postgresql_url = args.postgresql_url
mysql_url = args.mysql_url
owner_id = args.owner

# i think someone ran a users cleanup job. a lot of them were removed...
known_users = set()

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
    isRegistered -> users.device_id=NULL
    userID -> users.user_id
    extID -> users.device_id if !isRegistered
    userName -> users.name
    stars -> users.stars AND users.stars_max
    demons -> users.demons
    icon -> users.icon
    color1 -> users.color1
    color2 -> users.color2
    color3 -> users.color3
    iconType -> users.icon_type
    coins -> users.coins
    userCoins -> ❌
    special -> users.special
    gameVersion -> users.stats_version
    secret -> ❌
    accIcon -> users.cube
    accShip -> users.ship
    accBall -> users.ball
    accBird -> users.ufo
    accDart -> users.wave
    accRobot -> users.robot
    accGlow -> users.special=2
    accSwing -> users.swing
    accJetpack -> users.jetpack
    dinfo -> users.demon_info
    sinfo -> users.star_info
    pinfo -> ❌
    creatorPoints -> users.points
    IP -> users.stats_ip
    lastPlayed -> users.stats_updated
    diamonds -> users.diamonds
    moons -> ❌
    orbs -> ❌
    completedLvls -> ❌
    accSpider -> users.spider
    accExplosion -> users.explosion
    chest1time -> chests.time WHERE chests.type=1
    chest2time -> chests.time WHERE chests.type=2
    chest1count -> chests.count WHERE chests.type=1
    chest2count -> chests.count WHERE chests.type=2
    isBanned -> bans.type='leaderboard'
    isCreatorBanned bans.type='creator'
    isCommentBanned bans.type='comment'
    banReason -> bans.reason WHERE bans.type='leaderboard'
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
        user["accExplosion"], user["stars"]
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
        bans.append((user["userID"], 'leaderboard', user["banReason"]))

    if user["isCommentBanned"]:
        bans.append((user["userID"], 'comment', 'ban migrated from gmdprivateserver'))

    if user["isCreatorBanned"]:
        bans.append((user["userID"], 'creator', 'ban migrated from gmdprivateserver'))

    return users, chests, bans

def map_stat_gain(action):
    """
    account -> user_id
    value -> stars, stars_max
    value2 -> coins
    value3 -> demons
    value4 (user coins) -> ❌
    value5 (diamonds) -> ❌
    value6 (moons) -> ❌
    timestamp -> timestamp
    """
    timestamp = datetime.datetime.fromtimestamp(action["timestamp"], datetime.timezone.utc)

    # the fact that someone did this makes things harder
    # even if invalid we will try our best
    invalid_filter = ("1.0E+65", "1.0E+130")

    stars = action["value"]
    if stars in invalid_filter:
        stars = 2147483647

    coins = action["value2"]
    if coins in invalid_filter:
        coins = 2147483647

    demons = action["value3"]
    if demons in invalid_filter:
        demons = 2147483647

    return (action["account"], stars, stars, coins, demons, timestamp)

def create_reupload_user(mconn: mysql.connector.MySQLConnection, pconn: psycopg.Connection):
    with mconn.cursor(dictionary=True) as cur:
        cur.execute("SELECT * FROM accounts WHERE userName='Reupload';")
        reupload_acc = cur.fetchone()
        reupload_acc_id = reupload_acc["accountID"]

        cur.execute("SELECT * FROM users WHERE extID='%s' LIMIT 1;", (reupload_acc_id,))
        reupload_user = cur.fetchone()
        reupload_user_id = reupload_user['userID']

        account_register = datetime.datetime.fromtimestamp(reupload_acc["registerDate"], datetime.timezone.utc)

    with pconn.transaction():
        with pconn.cursor() as cur:
            cur.execute("SELECT 1 FROM accounts WHERE account_id=%s", (reupload_acc_id,))
            if cur.fetchone():
                return reupload_user_id, reupload_acc_id

            cur.execute("""INSERT INTO users
                    (user_id, name, system)
                OVERRIDING SYSTEM VALUE
                VALUES
                    (%s, 'Reupload', TRUE)""", (reupload_user_id,))

            cur.execute("""INSERT INTO accounts
                       (account_id, name, password, gjp2, email, user_id, registration)
                   OVERRIDING SYSTEM VALUE
                   VALUES
                       (%s, 'Reupload', '', '', '', %s, %s)""", (reupload_acc_id, reupload_user_id, account_register))


    return reupload_user_id, reupload_acc_id

def copy_user_data(pconn: psycopg.Connection, users, chests, bans, stat_gains):
    with pconn.transaction():
        with pconn.cursor() as curr:
            max_user = 0

            with curr.copy("""COPY users (
                user_id, device_id, name, stars,
                demons, icon, color1, color2,
                color3, icon_type, coins, special,
                stats_version, cube, ship, ball,
                ufo, wave, robot, swing,
                jetpack, demon_info, star_info, points,
                stats_ip, stats_updated, diamonds, spider,
                explosion, stars_max
            ) FROM STDIN""") as copy:
                for row in users:
                    if row[0] > max_user:
                        max_user = row[0]

                    copy.write_row(row)

            with curr.copy("""COPY chests
                (user_id, type, count, time)
            FROM STDIN""") as copy:
                for row in chests:
                    copy.write_row(row)

            with curr.copy("""COPY bans
                (user_id, type, reason)
            FROM STDIN""") as copy:
                for row in bans:
                    copy.write_row(row)

            with curr.copy("""COPY user_stat_gains
                (user_id, stars, stars_max, coins, demons, timestamp)
            FROM STDIN""") as copy:
                for row in stat_gains:
                    copy.write_row(row)

            max_user += 1
            print(f"resetting sequence to {max_user}")
            curr.execute(f"ALTER TABLE users ALTER COLUMN user_id RESTART WITH {max_user}")

def translate_user_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_user, reupload_id):
    translated_users = 0
    translated_stat_gains = 0

    users = []
    chests = []
    bans = []
    stat_gains = []

    print("fetching users")

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM users")
        for user in mysql_cursor:
            known_users.add(user["userID"])

            nuser, nchests, nbans = map_user(user, reupload_id)

            # skip reupload
            if user["userID"] != reupload_user:
                users.extend(nuser)
            chests.extend(nchests)
            bans.extend(nbans)

            translated_users += 1

        mysql_cursor.execute("SELECT * FROM actions WHERE type='9'")
        for action in mysql_cursor:
            # according to the records about 400 users were removed. these were likely previously registered users?
            if action["account"] not in known_users:
                continue

            stat_gains.append(map_stat_gain(action))
            translated_stat_gains += 1

    print(f"copying {translated_users} users, {translated_stat_gains} stat gains")
    copy_user_data(pconn, users, chests, bans, stat_gains)
    return translated_users

def map_account(account, system_account):
    """
    userName -> accounts.name
    password -> accounts.password
    gjp2 -> accounts.gjp2
    email -> accounts.email
    accountID -> accounts.account_id
    isAdmin -> accounts.permission_level=2
    isHeadAdmin -> accounts.permission_level=1
    isListMod -> ❌
    helperBanned -> bans.ban_type='send'
    shadowBanned -> ❌
    mS -> accounts.message_status
    frS -> accounts.friend_status
    cS -> accounts.comment_status
    legacyAccToken -> accounts.legacy_token
    legacyAccGJP2 -> accounts.legacy_gjp2
    youtubeurl -> accounts.youtube
    twitter -> accounts.twitter
    twitch -> accounts.twitch
    salt -> ❌
    registerDate -> accounts.registration
    friendsCount -> ❌
    discordID -> ❌
    discordLinkReq -> ❌
    isActive -> accounts.activated
    ip -> accounts.last_ip
    passwordResetKey -> accounts.reset_key
    passwordResetTime -> accounts.reset_time

    userID -> accounts.user_id (added from join)
    """

    accounts = []
    bans = []

    permission_level = 0
    if account["isHeadAdmin"]:
        permission_level = 2
    elif account["isAdmin"]:
        permission_level = 1

    if account["accountID"] == owner_id:
        if permission_level < 2:
            print("warning: ownership is being given to someone who is not currently admin")

        permission_level = 3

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

    account_disabled = account["isActive"]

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
        bans.append((account["userID"], 'send', 'ban migrated from gmdprivateserver'))

    return accounts, bans

def map_session(session):
    """
    loginId -> ❌
    accountID -> account_id
    ip -> ip
    sessionStart -> creation
    """
    session_time = datetime.datetime.fromtimestamp(session["sessionStart"], datetime.timezone.utc)
    return (session["accountID"], session["ip"], session_time)

def map_token(token):
    """
    authid -> ❌
    accountid -> account_id
    authkey -> key
    created -> creation
    ip -> origin_ip
    """
    token_time = datetime.datetime.fromtimestamp(token["created"], datetime.timezone.utc)
    return (token["accountid"], token["authkey"], token_time, token["ip"])

def map_login_action(action):
    """
    ID -> ❌
    type -> '1' || '6' => successful = false, '2'=> successful = true
    value -> username
    timestamp -> timestamp
    value2 -> ip
    """
    successful = False
    if action["type"] == 2:
        successful = True

    timestamp = datetime.datetime.fromtimestamp(action["timestamp"], datetime.timezone.utc)
    ip = action["value2"].split(",")[0]

    return (successful, action["value"], timestamp, ip)

def copy_account_data(pconn: psycopg.Connection, accounts, bans, sessions, tokens, logins):
    with pconn.transaction():
        with pconn.cursor() as curr:
            max_id = 0

            with curr.copy("""COPY accounts (
                name, password, gjp2,
                email, account_id, permission_level,
                message_status, friend_status, comment_status,
                legacy_token, legacy_gjp2, youtube,
                twitter, twitch, registration,
                activated, last_ip, reset_key,
                reset_time, user_id, backup_filename
            ) FROM STDIN""") as copy:
                for row in accounts:
                    if row[4] > max_id:
                        max_id = row[4]

                    copy.write_row(row)

            with curr.copy("""COPY bans
                (user_id, type, reason)
            FROM STDIN""") as copy:
                for row in bans:
                    copy.write_row(row)

            with curr.copy("""COPY sessions
                (account_id, ip, creation)
            FROM STDIN""") as copy:
                for row in sessions:
                    copy.write_row(row)

            with curr.copy("""COPY tokens
                (account_id, key, creation, origin_ip)
            FROM STDIN""") as copy:
                for row in tokens:
                    copy.write_row(row)

            with curr.copy("""COPY auth_attempts
                (successful, username, timestamp, ip)
            FROM STDIN""") as copy:
                for row in logins:
                    copy.write_row(row)

            max_id += 1
            print(f"resetting sequence to {max_id}")
            curr.execute(f"ALTER TABLE accounts ALTER COLUMN account_id RESTART WITH {max_id}")

def translate_account_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_acc):
    translated_accounts = 0
    translated_sessions = 0
    translated_tokens = 0
    translated_logins = 0

    accounts = []
    bans = []
    sessions = []
    tokens = []
    logins = []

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

        mysql_cursor.execute("SELECT * FROM actions WHERE type IN (1,2,6)")
        for login in mysql_cursor:
            logins.append(map_login_action(login))
            translated_logins += 1

    print(f"copying {translated_accounts} accounts, {translated_sessions} sessions, {translated_tokens} tokens, {translated_logins} login attempts")
    copy_account_data(pconn, accounts, bans, sessions, tokens, logins)
    return translated_accounts

def map_song(song, is_reupload, system_acc):
    """
    ID -> songs.song_id
    name -> songs.title
    authorID -> songs.artist_id
    authorName -> songs.artist_name
    size -> songs.size
    download -> songs.download
    hash -> ❌
    isDisabled -> ❌
    levelsCount -> ❌
    reuploadTime -> reupload_songs.timestamp
    """
    songs = []
    reupload_songs = []

    download_link = song["download"]
    if ":" not in download_link:
        download_link = urllib.parse.unquote(download_link)

    if song["reuploadTime"]:
        reupload_time = datetime.datetime.fromtimestamp(song["reuploadTime"], datetime.timezone.utc)
    else:
        reupload_time = datetime.datetime.now(datetime.timezone.utc)

    song_source = 0
    if song["ID"] >= 10000000:
        song_source = 1

    songs.append((
        song["ID"], song["name"], song["authorID"],
        song["authorName"], song["size"], download_link,
        reupload_time, song_source
    ))

    if is_reupload:
        reupload_songs.append((song["ID"], ))

    return songs, reupload_songs

def copy_song_data(pconn: psycopg.Connection, songs, reupload_songs):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY songs (
                song_id, title, artist_id,
                artist_name, size, download,
                timestamp, ingame_song_source
            ) FROM STDIN""") as copy:
                for row in songs:
                    copy.write_row(row)

            max_id = 0
            with curr.copy("""COPY reupload_songs
                (reupload_song_id)
            FROM STDIN""") as copy:
                for row in reupload_songs:
                    if row[0] > max_id:
                        max_id = row[0]

                    copy.write_row(row)

            max_id += 1
            print(f"resetting sequence to {max_id}")
            curr.execute(f"ALTER TABLE reupload_songs ALTER COLUMN reupload_song_id RESTART WITH {max_id}")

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
    gameVersion -> levels.game_version
    binaryVersion -> ❌
    userName -> ❌
    levelID -> levels.level_id
    levelName -> levels.name
    levelDesc -> levels.description
    levelVersion -> levels.version
    levelLength -> levels.length
    audioTrack -> levels.audio_track
    auto -> levels.auto
    password -> levels.password
    original -> levels.original
    twoPlayer -> levels.two_player
    songID -> levels.song_id
    songIDs -> ❌
    sfxIDs -> ❌
    objects -> levels.object_count
    coins -> ❌
    requestedStars -> ❌
    extraString -> levels.capacity_string
    levelString -> levels.data_filename={id}
    levelInfo -> levels.replay
    secret -> ❌
    starDifficulty -> levels.difficulty
    downloads -> levels.downloads
    likes -> levels.likes
    starDemon -> level.level_difficulty_demon
    starAuto -> levels.difficulty_auto
    starStars -> levels.stars
    uploadDate -> levels.upload_date
    updateDate -> levels.update_date
    rateDate -> levels.rate_date
    starCoins -> ❌
    starFeatured -> levels.rating=1
    starHall -> ❌
    starEpic -> levels.rating=2
    starDemonDiff -> ❌
    userID -> levels.author_id
    extID -> ❌
    unlisted -> levels.unlisted
    originalReup -> actions.action_value_1, actions.action_on={level_id}, actions.action_type='level_reupload'
    hostname -> levels.upload_ip
    isCPShared -> ❌
    isDeleted -> ❌
    isLDM -> ❌
    unlisted2 -> ❌
    wt -> ❌
    wt2 -> ❌
    ts -> ❌
    settingsString -> ❌
    giveNoCP -> levels.disable_points
    """
    actions = []
    levels = []
    level_data = []

    given_points = 0
    level_rating = 0

    if level["starStars"] > 0:
        given_points += 1

    if level["starFeatured"]:
        level_rating = 1
        given_points += 1

    if level["starEpic"]:
        level_rating = 2
        given_points += level["starEpic"] * 2

    level_filename = str(level["levelID"])

    description = gj_b64decode(level["levelDesc"])

    upload_date = datetime.datetime.fromtimestamp(level["uploadDate"], datetime.timezone.utc)
    update_date = datetime.datetime.fromtimestamp(level["updateDate"], datetime.timezone.utc)

    rate_date = None
    if level["rateDate"] != 0:
        rate_date = datetime.datetime.fromtimestamp(level["rateDate"], datetime.timezone.utc)

    levels.append((
        level["levelID"], level["starDifficulty"]//10, level["downloads"] - 300,
        level["likes"] - 100, level["starDemon"], level["starAuto"],
        level["starStars"], upload_date,
        rate_date, level_rating, level["userID"],
        level["unlisted"], level["giveNoCP"],
        given_points, bool(level["originalReup"])
    ))

    level_data.append((
        level["gameVersion"], level["levelID"], level["levelName"],
        description, level["levelVersion"], level["levelLength"],
        level["audioTrack"], level["auto"], level["password"],
        level["original"], level["twoPlayer"], level["songID"],
        level["objects"], level["extraString"], level_filename,
        level["levelInfo"], update_date, level["levelStringHash"]
    ))

    actions.append((None, level["userID"], 'level_upload', level["levelID"], None, upload_date))

    if level["originalReup"]:
        actions.append((system_acc, None, 'level_reupload', level["levelID"], Jsonb({"level_id": level["originalReup"]}), upload_date))

    return levels, actions, level_data

def copy_level_data(pconn: psycopg.Connection, levels, actions, level_data):
    with pconn.transaction():
        with pconn.cursor() as curr:
            max_id = 0

            with curr.copy("""COPY levels (
                level_id, difficulty, downloads,
                likes, difficulty_demon, difficulty_auto,
                stars, upload_date,
                rate_date, rating, author_id,
                unlisted, disable_points,
                given_points, reupload
            ) FROM STDIN""") as copy:
                for row in levels:
                    if row[0] > max_id:
                        max_id = row[0]

                    copy.write_row(row)

            with curr.copy("""COPY level_data (
                game_version, level_id, name,
                description, version, length,
                audio_track, auto, password,
                original, two_player, song_id,
                object_count, capacity_string, data_filename,
                replay, created_at, data_hash
            ) FROM STDIN""") as copy:
                for row in level_data:
                    copy.write_row(row)

            with curr.copy("""COPY actions
                (by_account, by_user, type, on_id, value1, timestamp)
            FROM STDIN""") as copy:
                for row in actions:
                    copy.write_row(row)

            max_id += 1
            print(f"resetting sequence to {max_id}")
            curr.execute(f"ALTER TABLE levels ALTER COLUMN level_id RESTART WITH {max_id}")

def translate_level_data(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection, reupload_acc, reupload_user):
    levels = []
    actions = []
    level_data = []

    translated_levels = 0

    print("fetching levels")

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM levels")
        for level in mysql_cursor:
            # manual fix for orphaned levels (their users were deleted)
            if level["userID"] not in known_users:
                level["userID"] = reupload_user

            nlevels, nactions, nlevel_data = map_level(level, reupload_acc)
            levels.extend(nlevels)
            actions.extend(nactions)
            level_data.extend(nlevel_data)

            translated_levels += 1

    print(f"copying {translated_levels} levels")
    copy_level_data(pconn, levels, actions, level_data)
    return translated_levels

def map_comment(comment):
    """
    userID -> comments.author_id
    userName -> ❌
    comment -> comments.body
    secret -> ❌
    levelID -> comments.evel_id
    commentID -> comments.comment_id
    timestamp -> comments.timestamp
    likes -> comments.likes
    percent -> comments.percent
    isSpam -> comments.hidden
    """

    body = gj_b64decode(comment["comment"]).removeprefix("<cg>").removesuffix("</c>")

    timestamp = datetime.datetime.fromtimestamp(comment["timestamp"], datetime.timezone.utc)
    return (
        comment["userID"], body, comment["levelID"],
        comment["commentID"], timestamp, comment["likes"],
        comment["percent"], comment["isSpam"]
    )

def copy_comment_data(pconn: psycopg.Connection, comments):
    with pconn.transaction():
        with pconn.cursor() as curr:
            max_id = 0

            with curr.copy("""COPY comments (
                author_id, body, level_id,
                comment_id, timestamp, likes,
                percent, hidden
            ) FROM STDIN""") as copy:
                for row in comments:
                    if row[3] > max_id:
                        max_id = row[3]

                    copy.write_row(row)

            max_id += 1
            print(f"resetting sequence to {max_id}")
            curr.execute(f"ALTER TABLE comments ALTER COLUMN comment_id RESTART WITH {max_id}")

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

            if comment["userID"] not in known_users:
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

        return (like["itemID"], like["userID"], like["unencodedIp"], like["uploadDate"], value)
    else:
        if like["isLike"]:
            value = 1
        else:
            value = -1

        return (like["itemID"], like["userID"], like["unencodedIp"], like["uploadDate"], value, 'like')

def map_action_download(download):
    return (download["levelID"], None, download["unencodedIp"], download["uploadDate"], None, 'download')

def map_action_report(report):
    timestamp = datetime.datetime.now(datetime.timezone.utc)
    return (report["levelID"], None, report["unencodedIp"], timestamp, None, 'report')

def map_level_action(action):
    timestamp = datetime.datetime.fromtimestamp(action["timestamp"], datetime.timezone.utc)
    net = action["value2"].split(",")[0] # someone had an ip that was incompatible with psql inet

    if action["type"] == 4:
        return (int(action["value"]), None, net, timestamp, False) # we don't know
    else:
        action_type = 'like'
        value = 0
        if action["type"] == 7:
            action_type = "download"
            value = 1
        return (int(action["value"]), None, net, timestamp, value, action_type)

def copy_action_data(pconn: psycopg.Connection, level_actions, comment_actions):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY level_actions (
                level_id, user_id, ip, timestamp,
                value, type
            ) FROM STDIN""") as copy:
                for row in level_actions:
                    copy.write_row(row)

            with curr.copy("""COPY comment_actions (
                comment_id, user_id, ip,
                timestamp, is_like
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

        mysql_cursor.execute("SELECT *, INET6_NTOA(ip) as unencodedIp FROM actions_likes WHERE uploadDate > NOW() - INTERVAL 1 YEAR")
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

        mysql_cursor.execute("SELECT *, INET6_NTOA(ip) as unencodedIp FROM actions_downloads WHERE uploadDate > NOW() - INTERVAL 1 YEAR")
        for download in mysql_cursor:
            action = map_action_download(download)
            if action[0] not in levels_list:
                orphaned_actions += 1
                continue
            level_actions.append(action)

            translated_actions += 1

        reported_levels = defaultdict(int)
        mysql_cursor.execute("SELECT *, INET6_NTOA(hostname) as unencodedIp FROM reports")
        for report in mysql_cursor:
            action = map_action_report(report)
            if action[0] not in levels_list:
                orphaned_actions += 1
                continue
            level_actions.append(action)

            reported_levels[action[0]] += 1
            translated_actions += 1

        # 3 = like level, 4 = like comment, 7 = download level
        mysql_cursor.execute("SELECT * FROM actions WHERE type IN (3, 4, 7) AND timestamp > UNIX_TIMESTAMP(NOW() - INTERVAL 1 YEAR)")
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

    with pconn.transaction():
        with pconn.cursor() as curr:
            curr.executemany("UPDATE levels SET last_reported=NOW(), report_count=%s WHERE level_id=%s", [(v, k) for k, v in reported_levels.items()])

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
                account_id, level_id, difficulty,
                stars, rating, auto,
                demon, timestamp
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

        sent_levels = {}

        mysql_cursor.execute("SELECT * FROM suggest ORDER BY timestamp ASC")
        for suggest in mysql_cursor:
            if not suggest["suggestLevelId"] in levels_list:
                skipped_sends += 1
                continue

            sent_levels[suggest["suggestLevelId"]] = datetime.datetime.fromtimestamp(suggest["timestamp"], datetime.timezone.utc)

            sends.append(map_suggest(suggest))
            translated_sends += 1

    with pconn.transaction():
        with pconn.cursor() as curr:
            curr.executemany("UPDATE levels SET last_sent=%s WHERE level_id=%s", [(v, k) for k, v in sent_levels.items()])

    print(f"copying {translated_sends} sends (skipped {skipped_sends} orphaned sends)")
    copy_suggest_data(pconn, sends)
    return translated_sends

def map_share(share):
    """
    shareID -> ❌
    levelID -> level_id
    userID -> user_id
    """
    return (share["levelID"], share["userID"])

def copy_share_data(pconn: psycopg.Connection, shares):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY point_shares (
                level_id, user_id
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

def translate_color_string(s):
    r, g, b = [int(x) for x in s.split(",")]
    return (r << 16) | (g << 8) | b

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
    colors1 = pack["rgbcolors"]
    colors2 = pack["colors2"]
    if colors2 == "none" or colors2 == "":
        colors2 = colors1

    return (
        pack["ID"], pack["name"], pack["levels"],
        pack["stars"], pack["coins"], pack["difficulty"],
        translate_color_string(colors1), translate_color_string(colors2)
    )

def copy_pack_data(pconn: psycopg.Connection, packs):
    with pconn.transaction():
        with pconn.cursor() as curr:
            max_id = 0

            with curr.copy("""COPY map_packs (
                pack_id, name, levels,
                stars, coins, difficulty,
                text_color, bar_color
            ) FROM STDIN""") as copy:
                for row in packs:
                    if row[0] > max_id:
                        max_id = row[0]

                    copy.write_row(row)

            max_id += 1
            print(f"resetting sequence to {max_id}")
            curr.execute(f"ALTER TABLE map_packs ALTER COLUMN pack_id RESTART WITH {max_id}")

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

def map_delete_action(action):
    """
    value -> on_id
    value2 -> by_user
    timestamp -> timestamp

    type => 'level_delete'
    """
    timestamp = datetime.datetime.fromtimestamp(action["timestamp"], datetime.timezone.utc)
    return (None, action["value2"], timestamp, 'level_delete', action["value"], Jsonb({"reason": None}), None)

def map_mod_action(action):
    """
    the big one

    account -> by_account
    timestamp -> timestamp
    """

    value_dict = None
    action_type = None

    match action["type"]:
        case 1:
            on_id = action["value3"]
            normalized_difficulty = "na"
            match action["value"]:
                case "auto": normalized_difficulty = "auto"
                case "insane": normalized_difficulty = "insane"
                case "easy": normalized_difficulty = "easy"
                case "normal": normalized_difficulty = "normal"
                case "hard": normalized_difficulty = "hard"
                case "harder": normalized_difficulty = "harder"
                case "insane": normalized_difficulty = "insane"
                case "demon": normalized_difficulty = "demon"

            stars = 0
            try:
                stars = int(action["value2"])
            except:
                pass

            value_dict = {"stars": stars, "difficulty": normalized_difficulty}
            action_type = "level_rate"
        case 2:
            # feature level
            on_id = action["value3"]
            rating = 0
            if action["value"] == "1":
                rating = 1
            value_dict = {"rating": rating}
            action_type = "level_rate"
        case 3: return None
        case 4:
            # epic level
            on_id = action["value3"]
            rating = 0
            if action["value"] == "1":
                rating = 2
            value_dict = {"rating": rating}
            action_type = "level_rate"
        case 6:
            on_id = action["value3"]
            value_dict = {"reason": None}
            action_type = "level_delete"
        case 7:
            on_id = action["value3"]
            value_dict = action["value"]
            action_type = "legacy_level_account"
        case 8:
            on_id = action["value3"]
            value_dict = {"name": action["value"]}
            action_type = "level_edit"
        case 9:
            on_id = action["value3"]
            value_dict = {"password": int(action["value"])}
            action_type = "level_edit"
        case 11:
            if action["value2"] == "0" and action["value4"] == "0" and action["value5"] == 0:
                action_type = "legacy_share_points"
                on_id = action["value3"]
                value_dict = action["value"]
            else:
                action_type = "legacy_pack_edit"
                on_id = -1
                value_dict = {
                    "name": action["value"], "levels": action["value2"], "stars": int(action["value3"]),
                    "coins": int(action["value4"]), "color": action["value5"]
                }
        case 12:
            on_id = action["value3"]
            value_dict = {"unlisted": action["value"] == "1"}
            action_type = "level_publicity"
        case 13:
            on_id = action["value3"]
            value_dict = {"description": gj_b64decode(action["value"])}
            action_type = "level_edit"
        case 14:
            on_id = action["value3"]
            value_dict = {"disable_host_points": action["value"] != "1"}
            action_type = "level_rate"
        case 16:
            on_id = action["value3"]
            value_dict = {"song_id": int(action["value"])}
            action_type = "level_edit"
        case 22:
            on_id = action["value3"]
            action_type = "clear_shared_points"
        case _:
            raise Exception(f"unknown action {action}")

    timestamp = datetime.datetime.fromtimestamp(action["timestamp"], datetime.timezone.utc)
    json_value = None
    if value_dict:
        json_value = Jsonb(value_dict)

    return (action["account"], None, timestamp, action_type, on_id, json_value, None)

def copy_mod_action(pconn: psycopg.Connection, actions):
    with pconn.transaction():
        with pconn.cursor() as curr:
            with curr.copy("""COPY actions (
                by_account, by_user, timestamp, type, on_id, value1, value2
            ) FROM STDIN""") as copy:
                for row in actions:
                    copy.write_row(row)


def translate_actions(pconn: psycopg.Connection, mconn: mysql.connector.MySQLConnection):
    print("fetching mod actions")

    actions = []
    translated_actions = 0

    with mconn.cursor(dictionary=True) as mysql_cursor:
        mysql_cursor.execute("SELECT * FROM actions WHERE type=8")
        for action in mysql_cursor:
            actions.append(map_delete_action(action))
            translated_actions += 1

        mysql_cursor.execute("SELECT accountID from accounts")
        accounts_list = {x["accountID"] for x in mysql_cursor}

        mysql_cursor.execute("SELECT * FROM modactions")
        for action in mysql_cursor:
            if action["account"] not in accounts_list:
                action["account"] = None

            maction = map_mod_action(action)
            if maction:
                actions.append(maction)
                translated_actions += 1

    print(f"copying {translated_actions} mod actions")
    copy_mod_action(pconn, actions)
    return translated_actions

def clear_tables(pconn: psycopg.Connection):
    with pconn.transaction():
        with pconn.cursor() as cur:
            cur.execute("""TRUNCATE TABLE
                sessions, accounts, reupload_songs, songs, comments, bans, chests,
                users, levels, tokens, actions, user_stat_gains, level_actions, level_data,
                comment_actions, level_sends, point_shares, map_packs, auth_attempts;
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
        translate_comment_data(pconn, mconn, reupload_user)
        translate_sends(pconn, mconn)
        translate_shares(pconn, mconn)
        translate_map_packs(pconn, mconn)
        translate_actions(pconn, mconn)
        translate_level_actions_data(pconn, mconn)

print(f"done! ❤️")
