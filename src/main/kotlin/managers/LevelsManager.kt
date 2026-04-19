package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiLevel
import dev.xyze.lychee.api.models.ApiLevelUser
import dev.xyze.lychee.api.models.ApiSearchLevelsResponse
import dev.xyze.lychee.api.models.ApiSong
import dev.xyze.lychee.api.models.LevelRevision
import dev.xyze.lychee.api.models.PointShare
import dev.xyze.lychee.api.models.PointShareUser
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJMapPack
import dev.xyze.lychee.utils.BaseCommand
import dev.xyze.lychee.utils.CommandUserInfo
import dev.xyze.lychee.utils.webhook.ActionType
import dev.xyze.lychee.utils.webhook.DifficultyType
import dev.xyze.lychee.utils.webhook.LengthType
import dev.xyze.lychee.utils.webhook.RateWebhookActionBy
import dev.xyze.lychee.utils.webhook.RateWebhookLevel
import dev.xyze.lychee.utils.webhook.RateWebhookSong
import dev.xyze.lychee.utils.webhook.RatingType
import dev.xyze.lychee.utils.webhook.getMainSongInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import org.jooq.DSLContext
import org.jooq.JoinType
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.kotlin.coroutines.transactionCoroutine
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.enums.LevelActionTypes
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Bans
import org.jooq.lychee.tables.LevelActions
import org.jooq.lychee.tables.LevelData
import org.jooq.lychee.tables.LevelSends
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.MapPacks
import org.jooq.lychee.tables.PointShares
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.time.toKotlinInstant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toKotlinUuid

object LevelsManager {
    val registeredCommands: MutableMap<String, BaseCommand> = mutableMapOf()

    data class UploadLevelData(
        val name: String, val description: String, val version: Int, val length: Int,
        val audioTrack: Int, val gameVersion: Int, val auto: Boolean, val password: Int,
        val original: Int, val twoPlayer: Boolean, val songId: Int, val objectCount: Int,
        val replayString: String, val capacityString: String?, val uploadIp: InetAddress,
    )

    suspend fun createLevelData(dsl: DSLContext, info: UploadLevelData, levelId: Int, dataFilename: String): UUID? {
        val inet = Inet.inet(info.uploadIp)

        dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.ABANDONED_SINCE, DSL.currentOffsetDateTime())
            .where(
                LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull
                .and(LevelData.LEVEL_DATA.LEVEL_ID.eq(levelId)))
            .awaitFirstOrNull()

        return dsl.insertInto(
            LevelData.LEVEL_DATA,
            LevelData.LEVEL_DATA.LEVEL_ID, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
            LevelData.LEVEL_DATA.VERSION, LevelData.LEVEL_DATA.LENGTH, LevelData.LEVEL_DATA.AUDIO_TRACK,
            LevelData.LEVEL_DATA.GAME_VERSION, LevelData.LEVEL_DATA.AUTO, LevelData.LEVEL_DATA.PASSWORD,
            LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER, LevelData.LEVEL_DATA.SONG_ID,
            LevelData.LEVEL_DATA.OBJECT_COUNT, LevelData.LEVEL_DATA.REPLAY, LevelData.LEVEL_DATA.UPLOAD_IP,
            LevelData.LEVEL_DATA.CAPACITY_STRING, LevelData.LEVEL_DATA.DATA_FILENAME
        ).values(
            levelId, info.name, info.description,
            info.version, info.length, info.audioTrack,
            info.gameVersion, info.auto, info.password,
            info.original, info.twoPlayer, info.songId,
            info.objectCount, info.replayString, inet,
            info.capacityString, dataFilename
        ).returning(LevelData.LEVEL_DATA.DATA_ID).awaitSingle().dataId
    }

    suspend fun uploadLevel(
        info: UploadLevelData,
        accountId: Int?,
        authorId: Int,
        dataFilename: String,
        application: ApplicationData
    ): Int = application.dsl.transactionCoroutine { trx ->
        val isBanned = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Bans.BANS)
                    .where(
                        Bans.BANS.USER_ID.eq(authorId)
                            .and(Bans.BANS.TYPE.eq(BanTypes.CREATOR))
                    )
            )
        ).awaitSingle().value1()
        if (isBanned) {
            throw GJError(-1)
        }

        val possibleLevel = trx.dsl().select(Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.DATA_ID)
            .from(
                Levels.LEVELS
                .innerJoin(LevelData.LEVEL_DATA)
                .on(
                    Levels.LEVELS.LEVEL_ID.eq(LevelData.LEVEL_DATA.LEVEL_ID)
                    .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull)))
            .where(
                Levels.LEVELS.AUTHOR_ID.eq(authorId)
                .and(LevelData.LEVEL_DATA.NAME.eq(info.name))
                .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .orderBy(Levels.LEVELS.UPLOAD_DATE.desc())
            .awaitFirstOrNull()

        val inet = Inet.inet(info.uploadIp)

        if (possibleLevel != null) {
            val levelId = possibleLevel.value1()!!
            val oldDataId = possibleLevel.value2()!!

            val dataId = createLevelData(trx.dsl(), info, levelId, dataFilename)!!

            ActionsManager.insertLevelUpdate(
                trx.dsl(),
                ActionsManager.ActionsUserIdentifier(
                    accountId = accountId,
                    userId = authorId,
                    ip = info.uploadIp
                ), levelId, oldDataId, dataId
            )

            levelId
        } else {
            val levelId = trx.dsl().insertInto(
                Levels.LEVELS,
                Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.UPLOAD_IP
            ).values(authorId, inet)
                .returning(Levels.LEVELS.LEVEL_ID)
                .awaitSingle().levelId!!

            createLevelData(trx.dsl(), info, levelId, dataFilename)

            levelId
        }
    }

    suspend fun hasUploadedInPastHour(userId: Int, ip: InetAddress, application: ApplicationData): Boolean {
        val inet = Inet.inet(ip)
        val targetTime = OffsetDateTime.now().minusHours(1)

        return application.dsl.select(
            DSL.exists(
                DSL.selectOne()
                    .from(Levels.LEVELS)
                    .where(Levels.LEVELS.AUTHOR_ID.eq(userId).or(Levels.LEVELS.UPLOAD_IP.eq(inet)))
                    .and(Levels.LEVELS.UPLOAD_DATE.greaterThan(targetTime))
                    .and(Levels.LEVELS.SOFT_DELETED.isNull)
            )

        ).awaitSingle().value1()
    }

    @OptIn(ExperimentalUuidApi::class)
    suspend fun storeLevelData(levelData: String, application: ApplicationData): String {
        val uuid = Uuid.generateV7()
        val filename = uuid.toString()

        val levelPath = application.levelsDirectory.resolve(filename)

        withContext(Dispatchers.IO) {
            levelPath.toFile().writeText(levelData)
        }

        return filename
    }

    data class SearchLevelData(
        val query: String,
        val type: SearchLevelType,
        val diff: List<Int>?,
        val len: List<Int>?,
        val page: Int,
        val total: Int,
        val uncompleted: Boolean,
        val featured: Boolean,
        val epic: Boolean,
        val original: Boolean,
        val twoPlayer: Boolean,
        val gameVersion: Int,
        val noStar: Boolean,
        val star: Boolean,
        val audioTrack: Int?,
        val customSong: Boolean,
        val completedLevels: List<Int>?,

        val noCreatorPoints: Boolean = false,
        val currentUser: Int? = null,
    )

    enum class SearchLevelType {
        SEARCH_STRING, MOST_DOWNLOADED, MOST_LIKED,
        TRENDING, RECENT, USER_LEVELS, FEATURED, MAGIC, MAP_PACK,
        AWARDED, FOLLOWED, FRIENDS, SUPER, REPORTED, LIST, SENT;

        companion object {
            fun fromInt(type: Int) = when (type) {
                1 -> MOST_DOWNLOADED
                2 -> MOST_LIKED
                3 -> TRENDING
                4 -> RECENT
                5 -> USER_LEVELS
                6 -> FEATURED
                7 -> MAGIC
                10 -> MAP_PACK
                11 -> AWARDED
                12 -> FOLLOWED
                13 -> FRIENDS
                16 -> SUPER
                24 -> REPORTED
                26 -> LIST
                27 -> SENT
                else -> SEARCH_STRING
            }

            fun fromString(s: String) = entries.find { it.name.equals(s, ignoreCase = true) }
        }
    }

    private fun buildSearchQuery(params: SearchLevelData, isCount: Boolean, application: ApplicationData): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Levels.LEVELS)

        if (isCount) {
            query.addSelect(DSL.count(Levels.LEVELS.LEVEL_ID))
        } else {
            // beautiful fetch query
            query.addSelect(
                Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
                LevelData.LEVEL_DATA.VERSION, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DIFFICULTY,
                Levels.LEVELS.DOWNLOADS, LevelData.LEVEL_DATA.AUDIO_TRACK, LevelData.LEVEL_DATA.GAME_VERSION,
                Levels.LEVELS.LIKES, Levels.LEVELS.STARS, Levels.LEVELS.RATING,
                LevelData.LEVEL_DATA.PASSWORD, Levels.LEVELS.UPLOAD_DATE, LevelData.LEVEL_DATA.CREATED_AT,
                LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER, LevelData.LEVEL_DATA.SONG_ID,
                LevelData.LEVEL_DATA.OBJECT_COUNT, Levels.LEVELS.DIFFICULTY_DEMON, Levels.LEVELS.DIFFICULTY_AUTO,
                LevelData.LEVEL_DATA.LENGTH,
                Songs.SONGS.TITLE, Songs.SONGS.ARTIST_ID, Songs.SONGS.ARTIST_NAME,
                Songs.SONGS.SIZE, Songs.SONGS.VIDEO, Songs.SONGS.ARTIST_YOUTUBE,
                Songs.SONGS.DOWNLOAD,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.NAME
            )
        }

        query.addJoin(
            LevelData.LEVEL_DATA, LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
            .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))

        query.addConditions(LevelData.LEVEL_DATA.GAME_VERSION.lessOrEqual(params.gameVersion))

        if (params.epic || params.type == SearchLevelType.SUPER) {
            query.addConditions(Levels.LEVELS.RATING.greaterThan(1))
        } else if (params.featured || params.type == SearchLevelType.FEATURED) {
            query.addConditions(Levels.LEVELS.RATING.greaterThan(0))
        }

        if (params.original) {
            query.addConditions(LevelData.LEVEL_DATA.ORIGINAL.notEqual(0))
        }

        // these are directly copied from GMDPrivateServer
        if (params.type == SearchLevelType.TRENDING) {
            query.addConditions(Levels.LEVELS.UPLOAD_DATE.greaterThan(DSL.currentOffsetDateTime().sub(7)))
        }

        if (params.type == SearchLevelType.MAGIC) {
            query.addConditions(
                LevelData.LEVEL_DATA.OBJECT_COUNT.greaterThan(9999),
                Levels.LEVELS.STARS.eq(0)
            )
        }

        if (params.noCreatorPoints) {
            query.addConditions(Levels.LEVELS.DISABLE_POINTS.eq(true))
        }

        var handleUnlisted = false
        if (params.query.isNotEmpty()) {
            when (params.type) {
                SearchLevelType.SEARCH_STRING -> {
                    val possibleId = params.query.toIntOrNull()
                    if (possibleId != null) {
                        query.addConditions(
                            LevelData.LEVEL_DATA.NAME.startsWith(params.query)
                            .or(Levels.LEVELS.LEVEL_ID.equal(possibleId)))

                        // show unlisted iff the id matches
                        if (params.currentUser != null) {
                            query.addConditions(
                                Levels.LEVELS.UNLISTED.eq(false)
                                .or(Levels.LEVELS.LEVEL_ID.eq(possibleId))
                                .or(Levels.LEVELS.AUTHOR_ID.eq(params.currentUser))
                            )
                        } else {
                            query.addConditions(
                                Levels.LEVELS.UNLISTED.eq(false)
                                .or(Levels.LEVELS.LEVEL_ID.eq(possibleId))
                            )
                        }

                        handleUnlisted = true
                    } else {
                        query.addConditions(LevelData.LEVEL_DATA.NAME.startsWith(params.query))
                    }
                }
                SearchLevelType.USER_LEVELS -> {
                    val userId = params.query.toIntOrNull() ?: 0
                    query.addConditions(Levels.LEVELS.AUTHOR_ID.equal(userId))

                    if (userId == params.currentUser) {
                        handleUnlisted = true
                    }
                }
                SearchLevelType.MAP_PACK -> {
                    val levels = params.query.split(',')
                        // matching the behavior of php's int to string by trimming whitespace and then stopping at first invalid
                        .takeLast(100)
                        .mapNotNull { s -> s
                            .trimStart()
                            .takeWhile { it.isDigit() }
                            .toIntOrNull()
                        }
                    query.addConditions(
                        Levels.LEVELS.LEVEL_ID.`in`(levels)
                    )
                }
                else -> {}
            }
        }

        if (!handleUnlisted) {
            // bypass unlisted if it's your own level
            if (params.currentUser != null) {
                query.addConditions(
                    Levels.LEVELS.UNLISTED.eq(false)
                    .or(Levels.LEVELS.AUTHOR_ID.eq(params.currentUser))
                )
            } else {
                query.addConditions(Levels.LEVELS.UNLISTED.eq(false))
            }
        }

        query.addConditions(Levels.LEVELS.SOFT_DELETED.isNull)

        if (params.twoPlayer) {
            query.addConditions(LevelData.LEVEL_DATA.TWO_PLAYER.eq(true))
        }

        if (params.noStar) {
            query.addConditions(Levels.LEVELS.STARS.eq(0))
        }

        if (params.star || params.type == SearchLevelType.AWARDED) {
            query.addConditions(Levels.LEVELS.STARS.notEqual(0))
        }

        if (params.uncompleted && params.completedLevels != null) {
            query.addConditions(Levels.LEVELS.LEVEL_ID.notIn(params.completedLevels))
        }

        if (!params.len.isNullOrEmpty()) {
            query.addConditions(
                LevelData.LEVEL_DATA.LENGTH.`in`(params.len)
            )
        }

        if (!params.diff.isNullOrEmpty()) {
            // special diff filter
            if (params.diff.size == 1) {
                when (val specialFilter = params.diff.first()) {
                    -1 -> query.addConditions(
                        Levels.LEVELS.DIFFICULTY.eq(0)
                        .and(Levels.LEVELS.DIFFICULTY_DEMON.eq(false))
                        .and(Levels.LEVELS.DIFFICULTY_AUTO.eq(false)))
                    -2 -> query.addConditions(Levels.LEVELS.DIFFICULTY_DEMON.eq(true))
                    -3 -> query.addConditions(Levels.LEVELS.DIFFICULTY_AUTO.eq(true))
                    else -> if (specialFilter in 1..5)
                        query.addConditions(
                            Levels.LEVELS.DIFFICULTY.eq(specialFilter)
                            .and(Levels.LEVELS.DIFFICULTY_DEMON.eq(false))
                            .and(Levels.LEVELS.DIFFICULTY_AUTO.eq(false)))
                }
            } else {
                val diffsOnly = params.diff.filter { it in 1..5 }
                query.addConditions(
                    Levels.LEVELS.DIFFICULTY.`in`(diffsOnly)
                        .and(Levels.LEVELS.DIFFICULTY_DEMON.eq(false))
                        .and(Levels.LEVELS.DIFFICULTY_AUTO.eq(false))
                )
            }
        }

        if (params.audioTrack != null) {
            if (params.customSong) {
                query.addConditions(LevelData.LEVEL_DATA.SONG_ID.equal(params.audioTrack))
            } else {
                query.addConditions(
                    LevelData.LEVEL_DATA.AUDIO_TRACK.equal(params.audioTrack - 1)
                    .and(LevelData.LEVEL_DATA.SONG_ID.eq(DSL.inline(0))))
            }
        } else if (params.customSong) {
            query.addConditions(LevelData.LEVEL_DATA.SONG_ID.notEqual(DSL.inline(0)))
        }

        if (!isCount) {
            query.addJoin(
                Songs.SONGS, JoinType.LEFT_OUTER_JOIN, LevelData.LEVEL_DATA.SONG_ID.eq(
                    Songs.SONGS.SONG_ID))
            query.addJoin(
                Accounts.ACCOUNTS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.AUTHOR_ID.eq(
                    Accounts.ACCOUNTS.USER_ID))
            query.addJoin(Users.USERS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.AUTHOR_ID.eq(Users.USERS.USER_ID))

            val total = 10 // gd is weird with this value, fix to 10 levels
            val offset = params.page * total

            when (params.type) {
                SearchLevelType.FEATURED, SearchLevelType.SUPER, SearchLevelType.AWARDED -> {
                    query.addOrderBy(Levels.LEVELS.RATE_DATE.desc(), Levels.LEVELS.UPLOAD_DATE.desc())
                }
                SearchLevelType.RECENT, SearchLevelType.USER_LEVELS, SearchLevelType.MAGIC -> {
                    query.addOrderBy(Levels.LEVELS.UPLOAD_DATE.desc())
                }
                SearchLevelType.MOST_DOWNLOADED -> {
                    query.addOrderBy(Levels.LEVELS.DOWNLOADS.desc())
                }
                SearchLevelType.MOST_LIKED, SearchLevelType.TRENDING -> {
                    query.addOrderBy(Levels.LEVELS.LIKES.desc())
                }
                else -> {}
            }

            query.addOffset(offset)
            query.addLimit(total)
        }

        return query
    }

    private fun mapApiLevelRecord(record: Record, levelData: String? = null, withRecord: Boolean = false): ApiLevel {
        val songTitle = if (levelData == null)
            record.get(Songs.SONGS.TITLE)
        else null

        // support levels that use unknown song ids
        val songInfo = if (songTitle != null)
            ApiSong(
                id = record.get(LevelData.LEVEL_DATA.SONG_ID)!!,
                title = songTitle,
                artistId = record.get(Songs.SONGS.ARTIST_ID)!!,
                artistName = record.get(Songs.SONGS.ARTIST_NAME)!!,
                size = record.get(Songs.SONGS.SIZE)!!.toFloat(),
                youtube = record.get(Songs.SONGS.VIDEO),
                artistYoutube = record.get(Songs.SONGS.ARTIST_YOUTUBE),
                artistApproved = true,
                priority = 0,
                download = record.get(Songs.SONGS.DOWNLOAD)!!
            ) else null

        return ApiLevel(
            id = record.get(Levels.LEVELS.LEVEL_ID)!!,
            name = record.get(LevelData.LEVEL_DATA.NAME)!!,
            description = record.get(LevelData.LEVEL_DATA.DESCRIPTION)!!,
            levelData = levelData,
            version = record.get(LevelData.LEVEL_DATA.VERSION)!!,
            author = ApiLevelUser(
                id = record.get(Levels.LEVELS.AUTHOR_ID)!!,
                name = record.get(Users.USERS.NAME)!!,
                account = if (levelData == null) record.get(Accounts.ACCOUNTS.ACCOUNT_ID) else null,
            ),
            difficulty = record.get(Levels.LEVELS.DIFFICULTY)!!,
            downloads = record.get(Levels.LEVELS.LIKES)!!,
            audioTrack = record.get(LevelData.LEVEL_DATA.AUDIO_TRACK)!!,
            gameVersion = record.get(LevelData.LEVEL_DATA.GAME_VERSION)!!,
            likes = record.get(Levels.LEVELS.LIKES)!!,
            length = record.get(LevelData.LEVEL_DATA.LENGTH)!!,
            demon = record.get(Levels.LEVELS.DIFFICULTY_DEMON)!!,
            stars = record.get(Levels.LEVELS.STARS)!!,
            rating = record.get(Levels.LEVELS.RATING)!!,
            auto = record.get(Levels.LEVELS.DIFFICULTY_AUTO)!!,
            replay = if (levelData != null && withRecord) record.get(LevelData.LEVEL_DATA.REPLAY) else null,
            password = record.get(LevelData.LEVEL_DATA.PASSWORD) ?: 0,
            uploadDate = record.get(Levels.LEVELS.UPLOAD_DATE)?.toInstant()?.toKotlinInstant(),
            updateDate = record.get(LevelData.LEVEL_DATA.CREATED_AT)?.toInstant()?.toKotlinInstant(),
            originalId = record.get(LevelData.LEVEL_DATA.ORIGINAL)!!,
            twoPlayer = record.get(LevelData.LEVEL_DATA.TWO_PLAYER)!!,
            songId = record.get(LevelData.LEVEL_DATA.SONG_ID) ?: 0,
            song = songInfo,
            capacityString = if (levelData != null) record.get(LevelData.LEVEL_DATA.CAPACITY_STRING) else null,
            objects = record.get(LevelData.LEVEL_DATA.OBJECT_COUNT)!!
        )
    }

    suspend fun searchLevels(params: SearchLevelData, application: ApplicationData): ApiSearchLevelsResponse {
        val totalCount = buildSearchQuery(params, true, application)
            .awaitSingle().get(0, Int::class.java)

        if (totalCount == 0) {
            return ApiSearchLevelsResponse(emptyList(), 0)
        }

        val levels = buildSearchQuery(params, false, application).map {
            mapApiLevelRecord(it)
        }

        return ApiSearchLevelsResponse(levels, totalCount)
    }

    @OptIn(ExperimentalUuidApi::class)
    fun getLevelRevisions(levelId: Int, application: ApplicationData): List<LevelRevision> {
        return application.dsl.select(LevelData.LEVEL_DATA.DATA_ID, LevelData.LEVEL_DATA.CREATED_AT, LevelData.LEVEL_DATA.ABANDONED_SINCE)
            .from(LevelData.LEVEL_DATA)
            .where(LevelData.LEVEL_DATA.LEVEL_ID.eq(levelId))
            .orderBy(LevelData.LEVEL_DATA.CREATED_AT.desc())
            .map { data ->
                LevelRevision(
                    data.get(LevelData.LEVEL_DATA.DATA_ID)!!.toKotlinUuid(),
                    data.get(LevelData.LEVEL_DATA.CREATED_AT)!!.toInstant().toKotlinInstant(),
                    data.get(LevelData.LEVEL_DATA.ABANDONED_SINCE)?.toInstant()?.toKotlinInstant(),
                )
            }
    }

    private suspend fun getLevelData(filename: String, application: ApplicationData): String {
        val levelPath = application.levelsDirectory.resolve(filename)
        if (!levelPath.isRegularFile()) {
            return ""
        }

        return withContext(Dispatchers.IO) {
            levelPath.readText()
        }
    }

    suspend fun clearLevelData(filename: String, application: ApplicationData) {
        val levelPath = application.levelsDirectory.resolve(filename)

        withContext(Dispatchers.IO) {
            levelPath.deleteIfExists()
        }
    }

    suspend fun downloadLevel(id: Int, withRecord: Boolean, application: ApplicationData): ApiLevel? {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, Levels.LEVELS.DIFFICULTY, LevelData.LEVEL_DATA.DATA_FILENAME,
            Levels.LEVELS.RATING, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
            LevelData.LEVEL_DATA.VERSION, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DOWNLOADS,
            LevelData.LEVEL_DATA.AUDIO_TRACK, LevelData.LEVEL_DATA.GAME_VERSION, Levels.LEVELS.LIKES,
            Levels.LEVELS.DIFFICULTY_DEMON, Levels.LEVELS.STARS, Levels.LEVELS.DIFFICULTY_AUTO,
            LevelData.LEVEL_DATA.REPLAY, LevelData.LEVEL_DATA.PASSWORD, Levels.LEVELS.UPLOAD_DATE,
            LevelData.LEVEL_DATA.CREATED_AT, LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER,
            LevelData.LEVEL_DATA.SONG_ID, LevelData.LEVEL_DATA.CAPACITY_STRING, LevelData.LEVEL_DATA.OBJECT_COUNT,
            LevelData.LEVEL_DATA.LENGTH,
        )
            .from(
                Levels.LEVELS.join(LevelData.LEVEL_DATA)
                .on(
                    LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                    .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
            )
            .where(
                Levels.LEVELS.LEVEL_ID.eq(id)
                .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .awaitFirstOrNull() ?: return null

        val levelData = getLevelData(levelRecord.getValue(LevelData.LEVEL_DATA.DATA_FILENAME)!!, application)
        return mapApiLevelRecord(levelRecord, levelData, withRecord)
    }

    data class MapPacksResponse(
        val packs: List<GJMapPack>,
        val offset: Int,
        val count: Int,
    )

    fun getSharedPoints(application: ApplicationData): List<PointShare> {
        val levelUser = Users.USERS.`as`("level_user")
        val shareUser = Users.USERS.`as`("share_user")

        val shares = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, Levels.LEVELS.AUTHOR_ID, levelUser.NAME,
            PointShares.POINT_SHARES.USER_ID, shareUser.NAME
        )
            .from(Levels.LEVELS)
            .innerJoin(PointShares.POINT_SHARES)
            .on(Levels.LEVELS.LEVEL_ID.eq(PointShares.POINT_SHARES.LEVEL_ID))
            .innerJoin(levelUser)
            .on(levelUser.USER_ID.eq(Levels.LEVELS.AUTHOR_ID))
            .innerJoin(shareUser)
            .on(shareUser.USER_ID.eq(PointShares.POINT_SHARES.USER_ID))
            .orderBy(Levels.LEVELS.LEVEL_ID.desc())

        val grouped = shares.groupBy {
            it.get(Levels.LEVELS.LEVEL_ID)!!
        }

        return grouped.map { (k, v) ->
            val levelInfo = v.first()

            PointShare(
                id = k,
                creatorName = levelInfo.get(levelUser.NAME)!!,
                creatorId = levelInfo.get(Levels.LEVELS.AUTHOR_ID)!!,
                shares = v.map {
                    PointShareUser(
                        name = it.get(shareUser.NAME)!!,
                        id = it.get(PointShares.POINT_SHARES.USER_ID)!!,
                    )
                }
            )
        }
    }

    fun getAllMapPacks(application: ApplicationData): MapPacksResponse {
        val packRecords = application.dsl.selectFrom(MapPacks.MAP_PACKS).map {
            GJMapPack(
                packId = it.packId!!,
                packName = it.name,
                levels = it.levels,
                stars = it.stars,
                coins = it.coins,
                difficulty = it.difficulty,
                textColor = it.textColor,
                barColor = it.barColor,
            )
        }

        return MapPacksResponse(
            packs = packRecords,
            offset = 0,
            count = packRecords.size
        )
    }

    suspend fun getMapPacks(page: Int, application: ApplicationData): MapPacksResponse {
        val packRecords = application.dsl.selectFrom(MapPacks.MAP_PACKS)
                .orderBy(MapPacks.MAP_PACKS.STARS.asc(), MapPacks.MAP_PACKS.ADDED.asc())
                .offset(page * 10)
                .limit(10)
                .map {
                    GJMapPack(
                        packId = it.packId!!,
                        packName = it.name,
                        levels = it.levels,
                        stars = it.stars,
                        coins = it.coins,
                        difficulty = it.difficulty,
                        textColor = it.textColor,
                        barColor = it.barColor,
                    )
                }

        val packCount = application.dsl.selectCount()
            .from(MapPacks.MAP_PACKS)
            .awaitSingle().value1()

        return MapPacksResponse(packRecords, page * 10, packCount)
    }

    suspend fun checkLevelExists(levelId: Int, application: ApplicationData): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Levels.LEVELS)
                    .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                    .and(Levels.LEVELS.SOFT_DELETED.isNull)
            )
        ).awaitSingle().value1()
    }

    private suspend fun hasActionForType(
        levelId: Int,
        ip: InetAddress,
        userId: Int?,
        type: LevelActionTypes,
        application: ApplicationData
    ): Boolean {
        if (!this.checkLevelExists(levelId, application)) {
            return true
        }

        val inet = Inet.inet(ip)

        if (userId != null) {
            return application.dsl.select(
                DSL.exists(
                    application.dsl.selectOne().from(LevelActions.LEVEL_ACTIONS)
                        .where(LevelActions.LEVEL_ACTIONS.LEVEL_ID.eq(levelId))
                        .and(LevelActions.LEVEL_ACTIONS.TYPE.eq(type))
                        .and(
                            LevelActions.LEVEL_ACTIONS.USER_ID.eq(userId)
                                .or(LevelActions.LEVEL_ACTIONS.IP.eq(inet))
                        )
                )
            ).awaitSingle().value1()
        }

        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(LevelActions.LEVEL_ACTIONS)
                    .where(LevelActions.LEVEL_ACTIONS.LEVEL_ID.eq(levelId))
                    .and(LevelActions.LEVEL_ACTIONS.TYPE.eq(type))
                    .and(LevelActions.LEVEL_ACTIONS.IP.eq(inet))
            )
        ).awaitSingle().value1()
    }

    suspend fun likeLevel(levelId: Int, isLike: Boolean, ip: InetAddress, userId: Int?, application: ApplicationData) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.LIKE, application)) {
            return
        }

        val inet = Inet.inet(ip)
        val value = if (isLike) 1 else -1

        application.dsl.transactionCoroutine { trx ->
            trx.dsl().insertInto(
                LevelActions.LEVEL_ACTIONS,
                LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
                LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
                LevelActions.LEVEL_ACTIONS.USER_ID)
                .values(levelId, value, LevelActionTypes.LIKE, inet, userId)
                .awaitSingle()

            trx.dsl().update(Levels.LEVELS)
                .set(Levels.LEVELS.LIKES, Levels.LEVELS.LIKES.plus(value))
                .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                .awaitSingle()
        }
    }

    suspend fun addLevelDownload(levelId: Int, ip: InetAddress, userId: Int?, application: ApplicationData) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.DOWNLOAD, application)) {
            return
        }

        val inet = Inet.inet(ip)

        application.dsl.transactionCoroutine { trx ->
            trx.dsl().insertInto(
                LevelActions.LEVEL_ACTIONS,
                LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
                LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
                LevelActions.LEVEL_ACTIONS.USER_ID)
                .values(levelId, 1, LevelActionTypes.DOWNLOAD, inet, userId)
                .awaitSingle()

            trx.dsl().update(Levels.LEVELS)
                .set(Levels.LEVELS.DOWNLOADS, Levels.LEVELS.DOWNLOADS.plus(1))
                .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                .awaitSingle()
        }
    }

    suspend fun addLevelReport(levelId: Int, ip: InetAddress, userId: Int?, application: ApplicationData) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.REPORT, application)) {
            return
        }

        val inet = Inet.inet(ip)

        application.dsl.transactionCoroutine { trx ->
            trx.dsl().insertInto(
                LevelActions.LEVEL_ACTIONS,
                LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
                LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
                LevelActions.LEVEL_ACTIONS.USER_ID)
                .values(levelId, 1, LevelActionTypes.REPORT, inet, userId)
                .awaitSingle()
        }
    }

    suspend fun suggestLevelDifficulty(levelId: Int, rating: Int, ip: InetAddress, userId: Int?, application: ApplicationData) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.DIFFICULTY, application)) {
            return
        }

        val inet = Inet.inet(ip)

        application.dsl.insertInto(
            LevelActions.LEVEL_ACTIONS,
            LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
            LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
            LevelActions.LEVEL_ACTIONS.USER_ID)
            .values(levelId, rating, LevelActionTypes.DIFFICULTY, inet, userId)
            .awaitSingle()
    }

    suspend fun suggestLevelStars(levelId: Int, rating: Int, ip: InetAddress, userId: Int?, application: ApplicationData) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.STARS, application)) {
            return
        }

        val inet = Inet.inet(ip)

        application.dsl.insertInto(
            LevelActions.LEVEL_ACTIONS,
            LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
            LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
            LevelActions.LEVEL_ACTIONS.USER_ID)
            .values(levelId, rating, LevelActionTypes.STARS, inet, userId)
            .awaitSingle()
    }

    suspend fun changeLevelCreator(levelId: Int, targetId: Int, application: ApplicationData) {
        val levelInfo = application.dsl.select(Levels.LEVELS.GIVEN_POINTS, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DISABLE_POINTS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val originalAuthor = levelInfo.value2()

        if (originalAuthor == targetId) {
            return
        }

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.AUTHOR_ID, targetId)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        // check if the user has shared points already
        val hasPointShare = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(PointShares.POINT_SHARES)
                    .where(PointShares.POINT_SHARES.USER_ID.eq(targetId))
                    .and(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            )
        ).awaitSingle().value1()

        val disableHostPoints = levelInfo.value3() ?: false
        val pointsMod = levelInfo.value1() ?: 0

        if (!disableHostPoints && pointsMod != 0) {
            application.dsl.update(Users.USERS)
                .set(Users.USERS.POINTS, Users.USERS.POINTS.sub(pointsMod))
                .where(Users.USERS.USER_ID.eq(originalAuthor))
                .awaitSingle()
        }

        if (hasPointShare) {
            // if host points are disabled and there's a share, we need to delete the points they have
            if (pointsMod == 0 || !disableHostPoints) {
                return
            }

            application.dsl.update(Users.USERS)
                .set(Users.USERS.POINTS, Users.USERS.POINTS.sub(pointsMod))
                .where(Users.USERS.USER_ID.eq(targetId))
                .awaitSingle()

            application.dsl.deleteFrom(PointShares.POINT_SHARES)
                .where(PointShares.POINT_SHARES.USER_ID.eq(targetId))
                .and(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
                .awaitSingle()

            return
        }

        if (disableHostPoints || pointsMod == 0) {
            return
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.add(pointsMod))
            .where(Users.USERS.USER_ID.eq(targetId))
            .awaitSingle()
    }

    suspend fun getLevelCreator(levelId: Int, application: ApplicationData): Int {
        return application.dsl.select(Levels.LEVELS.AUTHOR_ID)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle().value1()!!
    }

    suspend fun hasCreatedLevel(levelId: Int, userId: Int, application: ApplicationData): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(Levels.LEVELS)
                    .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                    .and(Levels.LEVELS.AUTHOR_ID.eq(userId))
            )
        ).awaitSingle().value1()
    }

    suspend fun canDeleteLevel(levelId: Int, userId: Int, application: ApplicationData): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(Levels.LEVELS)
                    .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                    .and(Levels.LEVELS.AUTHOR_ID.eq(userId))
                    .and(Levels.LEVELS.STARS.equal(0))
            )
        ).awaitSingle().value1()
    }

    suspend fun markLevelDeleted(levelId: Int, application: ApplicationData) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.SOFT_DELETED, DSL.currentOffsetDateTime())
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        this.updateLevelPoints(levelId, application)
    }

    suspend fun clearOldDeletedLevels(application: ApplicationData) {
        // delete old versions (abandoned at least 30 days ago)
        val oldData = application.dsl.select(Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.DATA_ID, LevelData.LEVEL_DATA.DATA_FILENAME)
            .from(Levels.LEVELS)
            .innerJoin(LevelData.LEVEL_DATA)
            .on(LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID))
            .where(Levels.LEVELS.SOFT_DELETED.le(DSL.currentOffsetDateTime().sub(30)))
            .or(LevelData.LEVEL_DATA.ABANDONED_SINCE.le(DSL.currentOffsetDateTime().sub(30)))

        for (level in oldData) {
            val filename = level.value3()!!
            clearLevelData(filename, application)

            val dataId = level.value2()!!
            application.dsl.deleteFrom(LevelData.LEVEL_DATA)
                .where(LevelData.LEVEL_DATA.DATA_ID.eq(dataId))
                .awaitSingle()
        }

        // delete levels with no data records
        application.dsl.deleteFrom(Levels.LEVELS)
            .whereNotExists(
                DSL.selectOne().from(LevelData.LEVEL_DATA)
                .where(LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)))
                .awaitSingle()

        ActionsManager.updateTaskTime("clear_old_levels", application)
    }

    data class LevelRating(
        val stars: Int,
        val rating: Int,
        val difficulty: Int,
        val auto: Boolean,
        val demon: Boolean,
    )

    suspend fun getOriginalLevelRating(levelId: Int, application: ApplicationData): LevelRating {
        val record = application.dsl.select(
            Levels.LEVELS.STARS, Levels.LEVELS.RATING, Levels.LEVELS.DIFFICULTY,
            Levels.LEVELS.DIFFICULTY_AUTO, Levels.LEVELS.DIFFICULTY_DEMON
        )
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        return LevelRating(
            record.value1()!!,
            record.value2()!!,
            record.value3()!!,
            record.value4()!!,
            record.value5()!!
        )
    }

    suspend fun updateLevelRating(levelId: Int, rating: Int, application: ApplicationData) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.RATING, rating)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
        this.updateLevelPoints(levelId, application)
    }

    suspend fun toggleHostPoints(levelId: Int, pointsDisabled: Boolean, application: ApplicationData) {
        val levelInfo = application.dsl.select(Levels.LEVELS.GIVEN_POINTS, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DISABLE_POINTS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val alreadyDisabled = levelInfo.value3()
        if (alreadyDisabled == pointsDisabled) {
            return
        }

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.DISABLE_POINTS, pointsDisabled)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val givenPoints = levelInfo.value1() ?: 0
        val author = levelInfo.value2()

        if (givenPoints == 0) {
            return
        }

        val pointsMod = if (pointsDisabled) -givenPoints else givenPoints

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.add(pointsMod))
            .where(Users.USERS.USER_ID.eq(author))
            .awaitSingle()
    }

    suspend fun lookupTarget(name: String, application: ApplicationData): Int? {
        val idLookup = name.toIntOrNull()
        if (idLookup != null) {
            return idLookup
        }

        return application.dsl.select(Users.USERS.USER_ID)
            .from(Users.USERS)
            .where(Users.USERS.NAME.equalIgnoreCase(name))
            .awaitFirstOrNull()?.value1()
    }

    suspend fun sharePoints(levelId: Int, targetUser: Int, application: ApplicationData) {
        val levelInfo = application.dsl.select(Levels.LEVELS.GIVEN_POINTS, Levels.LEVELS.AUTHOR_ID)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val givenPoints = levelInfo.value1()
        val author = levelInfo.value2()

        if (targetUser == author) {
            return
        }

        application.dsl.insertInto(PointShares.POINT_SHARES, PointShares.POINT_SHARES.LEVEL_ID, PointShares.POINT_SHARES.USER_ID)
            .values(levelId, targetUser)
            .awaitSingle()

        if (givenPoints == 0) {
            return
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.add(givenPoints))
            .where(Users.USERS.USER_ID.eq(targetUser))
            .awaitSingle()
    }

    suspend fun removeAllShares(levelId: Int, application: ApplicationData) {
        val sharedUsers = application.dsl.select(PointShares.POINT_SHARES.USER_ID)
            .from(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            .map { it.value1() }

        if (sharedUsers.isEmpty()) {
            return
        }

        application.dsl.deleteFrom(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val pointMod = application.dsl.select(Levels.LEVELS.GIVEN_POINTS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle().value1()

        if (pointMod == 0) {
            return
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.sub(pointMod))
            .where(Users.USERS.USER_ID.`in`(sharedUsers))
            .awaitSingle()
    }

    suspend fun createGenericUpdateWebhook(
        byAccount: Int,
        levelId: Int,
        commandName: String,
        commandAction: String,
        application: ApplicationData,
        reason: String? = null,
        verb: String = "was",
        private: Boolean = false
    ) {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.AUTHOR_ID, LevelData.LEVEL_DATA.NAME, Users.USERS.NAME
        )
            .from(
                Levels.LEVELS
                .join(LevelData.LEVEL_DATA)
                .on(
                    LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                    .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
                .join(Users.USERS)
                .on(
                    Users.USERS.USER_ID.eq(Levels.LEVELS.AUTHOR_ID)
                )
            )
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitFirstOrNull() ?: return

        val levelName = levelRecord.value2()!!
        val author = levelRecord.value3()!!

        val byName = application.dsl.select(Users.USERS.NAME)
            .from(Accounts.ACCOUNTS)
            .join(Users.USERS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(byAccount))
            .awaitSingle().value1()!!

        val reasonText = if (reason != null) "\nReason: $reason" else ""

        ActionsManager.postGenericWebhook(
            if (private) ActionsManager.WebhookType.MOD_ACTIONS else ActionsManager.WebhookType.PUBLIC_ACTIONS,
            "Command - $commandName",
            "_${levelName}_ by $author ($levelId) $verb $commandAction$reasonText",
            actionBy = RateWebhookActionBy(
                name = byName,
                id = byAccount
            ),
            application = application
        )
    }

    suspend fun createRateUpdateWebhook(
        byAccount: Int,
        levelId: Int,
        difficulty: DifficultyType,
        stars: Int,
        rating: RatingType,
        reason: String?,
        application: ApplicationData
    ) {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.AUTHOR_ID, LevelData.LEVEL_DATA.NAME, Users.USERS.NAME
        )
            .from(
                Levels.LEVELS
                .join(LevelData.LEVEL_DATA)
                .on(
                    LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                    .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
                .join(Users.USERS)
                .on(
                    Users.USERS.USER_ID.eq(Levels.LEVELS.AUTHOR_ID)
                )
            )
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitFirstOrNull() ?: return

        val levelName = levelRecord.value2()!!
        val author = levelRecord.value3()!!

        val byName = application.dsl.select(Users.USERS.NAME)
            .from(Accounts.ACCOUNTS)
            .join(Users.USERS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(byAccount))
            .awaitSingle().value1()!!

        val reasonText = reason ?: "No reason provided."

        val difficultyName = difficulty.description.replaceFirstChar { it.uppercase() }

        val ratingName = when (rating) {
            RatingType.NONE if stars == 0 -> "Unrated"
            RatingType.NONE -> "Rated"
            RatingType.FEATURE -> "Featured"
            RatingType.SUPER -> "Super'd"
        }

        ActionsManager.postGenericWebhook(
            ActionsManager.WebhookType.PUBLIC_ACTIONS,
            "Command - Rate",
            "_${levelName}_ by $author ($levelId) was rerated to ${stars}* $difficultyName ($ratingName)\nReason: $reasonText",
            actionBy = RateWebhookActionBy(
                name = byName,
                id = byAccount
            ),
            application = application
        )
    }

    suspend fun createRateWebhook(
        action: ActionType,
        byAccount: Int,
        levelId: Int,
        difficulty: DifficultyType,
        stars: Int,
        rating: RatingType,
        reason: String?,
        application: ApplicationData
    ) {
        // get all information for the level
        val levelRecord = application.dsl.select(
            Levels.LEVELS.DOWNLOADS, Levels.LEVELS.LIKES, Levels.LEVELS.AUTHOR_ID,
            LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.LENGTH, LevelData.LEVEL_DATA.SONG_ID,
            LevelData.LEVEL_DATA.AUDIO_TRACK, Users.USERS.NAME, Songs.SONGS.TITLE, Songs.SONGS.ARTIST_NAME
        )
            .from(
                Levels.LEVELS
                .join(LevelData.LEVEL_DATA)
                    .on(
                        LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                        .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
                .leftJoin(Songs.SONGS)
                    .on(Songs.SONGS.SONG_ID.eq(LevelData.LEVEL_DATA.SONG_ID))
                .join(Users.USERS)
                    .on(
                        Users.USERS.USER_ID.eq(Levels.LEVELS.AUTHOR_ID)
                )
            )
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitFirstOrNull() ?: return

        val length = when (levelRecord.get(LevelData.LEVEL_DATA.LENGTH)) {
            0 -> LengthType.TINY
            1 -> LengthType.SHORT
            2 -> LengthType.MEDIUM
            3 -> LengthType.LONG
            4 -> LengthType.EXTRA_LONG
            else -> LengthType.EXTRA_LONG
        }

        val audioTrack = levelRecord.get(LevelData.LEVEL_DATA.AUDIO_TRACK) ?: 0
        val song = if (audioTrack != 0) {
            getMainSongInfo(audioTrack)
        } else {
            RateWebhookSong(
                levelRecord.get(Songs.SONGS.TITLE) ?: "Unknown Song",
                levelRecord.get(Songs.SONGS.ARTIST_NAME) ?: "Unknown Artist"
            )
        }

        val byName = application.dsl.select(Users.USERS.NAME)
            .from(Accounts.ACCOUNTS)
            .join(Users.USERS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(byAccount))
            .awaitSingle().value1()!!

        ActionsManager.postRateWebhook(
            action = action,
            level = RateWebhookLevel(
                name = levelRecord.get(LevelData.LEVEL_DATA.NAME)!!,
                author = levelRecord.get(Users.USERS.NAME)!!,
                id = levelId,
                downloads = levelRecord.get(Levels.LEVELS.DOWNLOADS)!!,
                likes = levelRecord.get(Levels.LEVELS.LIKES)!!,
                length = length,
                difficulty = difficulty,
                rating = rating,
                stars = stars
            ),
            song = song,
            actionBy = RateWebhookActionBy(
                name = byName,
                id = byAccount
            ),
            reason = reason,
            application = application
        )
    }

    data class SendLevelParams(
        val difficulty: Int,
        val demon: Boolean,
        val auto: Boolean,
        val stars: Int,
        val rating: Int,
        val reason: String?
    )

    suspend fun sendLevel(levelId: Int, accountId: Int, ip: InetAddress, params: SendLevelParams, application: ApplicationData): Boolean {
        val inet = Inet.inet(ip)

        application.dsl.insertInto(
            LevelSends.LEVEL_SENDS,
            LevelSends.LEVEL_SENDS.LEVEL_ID, LevelSends.LEVEL_SENDS.ACCOUNT_ID, LevelSends.LEVEL_SENDS.IP,
            LevelSends.LEVEL_SENDS.DIFFICULTY, LevelSends.LEVEL_SENDS.DEMON, LevelSends.LEVEL_SENDS.AUTO,
            LevelSends.LEVEL_SENDS.STARS, LevelSends.LEVEL_SENDS.RATING, LevelSends.LEVEL_SENDS.REASON
        )
            .values(
                levelId, accountId, inet,
                params.difficulty, params.demon, params.auto,
                params.stars, params.rating, params.reason
            )
            .awaitSingle()

        return true
    }

    suspend fun rateLevel(levelId: Int, stars: Int, difficulty: Int, demon: Boolean, auto: Boolean, rating: Int, application: ApplicationData) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.STARS, stars)
            .set(Levels.LEVELS.DIFFICULTY, difficulty)
            .set(Levels.LEVELS.DIFFICULTY_DEMON, demon)
            .set(Levels.LEVELS.DIFFICULTY_AUTO, auto)
            .set(Levels.LEVELS.RATING, rating)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        this.updateLevelPoints(levelId, application)
    }

    /**
     * updates the points granted for a level after a rate is performed
     *
     * note: this method assumes that all point shares are up-to-date
     */
    suspend fun updateLevelPoints(levelId: Int, application: ApplicationData) {
        val level = application.dsl.select(
            Levels.LEVELS.STARS, Levels.LEVELS.RATING, Levels.LEVELS.GIVEN_POINTS,
            Levels.LEVELS.DISABLE_POINTS, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.SOFT_DELETED
        )
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        var projectedPoints = 0
        if (level.get(Levels.LEVELS.STARS)!! > 0) {
            projectedPoints++
        }

        val levelRating = level.get(Levels.LEVELS.RATING)!!
        if (levelRating >= 1) {
            projectedPoints += 1 // featured
        }

        if (levelRating >= 2) {
            projectedPoints += 2 // epic
        }

        if (level.get(Levels.LEVELS.SOFT_DELETED) != null) {
            projectedPoints = 0
        }

        val disableHostPoints = level.get(Levels.LEVELS.DISABLE_POINTS)!!
        val initialPoints = level.get(Levels.LEVELS.GIVEN_POINTS)!!
        val pointsMod = projectedPoints - initialPoints

        if (pointsMod == 0) {
            return
        }

        val sharedCreators = application.dsl.select(PointShares.POINT_SHARES.USER_ID)
            .from(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            .map { it.value1() }
            .toMutableList()

        if (!disableHostPoints) {
            sharedCreators.add(level.get(Levels.LEVELS.AUTHOR_ID))
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.plus(pointsMod))
            .where(Users.USERS.USER_ID.`in`(sharedCreators))
            .awaitSingle()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.GIVEN_POINTS, projectedPoints)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    suspend fun dispatchCommand(name: String, args: List<String>, userInfo: CommandUserInfo, application: ApplicationData): Boolean {
        val command = registeredCommands[name] ?: return false

        if (userInfo.permissions < command.requiredPermissions) {
            if (!command.allowCreator || !this.hasCreatedLevel(userInfo.levelId, userInfo.userId, application)) {
                return false
            }
        }

        return command.onCommand(userInfo, application, args)
    }

    fun registerCommand(command: BaseCommand) {
        if (registeredCommands.contains(command.name)) {
            throw IllegalStateException("attempted to register command that already exists")
        }

        registeredCommands[command.name] = command
    }
}