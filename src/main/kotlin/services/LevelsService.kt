package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import dev.xyze.lychee.gd.models.GJSong
import dev.xyze.lychee.gd.models.GJLevel
import dev.xyze.lychee.gd.models.GJMapPack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Users
import java.nio.file.Path
import org.jooq.impl.DSL.*
import org.jooq.*
import org.jooq.lychee.tables.MapPacks
import kotlin.io.path.readText
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private fun formatDate(time: OffsetDateTime): String {
    val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH,mm,ss")
    return fmt.format(time)
}

// magic constant by absolute
const val EPIC_FEATURE_SCORE = 184594917

class LevelsService(val database: DatabaseManager, val levelBaseDir: Path) {
    data class UploadLevelData(
        val name: String, val description: String, val version: Int, val length: Int,
        val audioTrack: Int, val gameVersion: Int, val auto: Boolean, val password: Int,
        val original: Int, val twoPlayer: Boolean, val songId: Int, val objectCount: Int,
        val replayString: String, val capacityString: String?
    )

    suspend fun uploadLevel(info: UploadLevelData, authorId: Int, dataFilename: String): Int {
        // this probably generates some really large query but that's okay
        return database.dsl.insertInto(Levels.LEVELS,
            Levels.LEVELS.NAME, Levels.LEVELS.DESCRIPTION, Levels.LEVELS.AUTHOR_ID,
            Levels.LEVELS.VERSION, Levels.LEVELS.LENGTH, Levels.LEVELS.AUDIO_TRACK,
            Levels.LEVELS.GAME_VERSION, Levels.LEVELS.AUTO, Levels.LEVELS.PASSWORD,
            Levels.LEVELS.ORIGINAL, Levels.LEVELS.TWO_PLAYER, Levels.LEVELS.SONG_ID,
            Levels.LEVELS.OBJECT_COUNT, Levels.LEVELS.REPLAY,
            Levels.LEVELS.CAPACITY_STRING, Levels.LEVELS.DATA_FILENAME
        ).values(
            info.name, info.description, authorId, info.version, info.length, info.audioTrack,
            info.gameVersion, info.auto, info.password, info.original, info.twoPlayer, info.songId,
            info.objectCount, info.replayString, info.capacityString, dataFilename
        )
        .onConflict(Levels.LEVELS.NAME, Levels.LEVELS.AUTHOR_ID)
        .doUpdate()
        .set(Levels.LEVELS.DESCRIPTION, info.description)
        .set(Levels.LEVELS.VERSION, info.version)
        .set(Levels.LEVELS.LENGTH, info.length)
        .set(Levels.LEVELS.AUDIO_TRACK, info.audioTrack)
        .set(Levels.LEVELS.GAME_VERSION, info.gameVersion)
        .set(Levels.LEVELS.AUTO, info.auto)
        .set(Levels.LEVELS.PASSWORD, info.password)
        .set(Levels.LEVELS.ORIGINAL, info.original)
        .set(Levels.LEVELS.TWO_PLAYER, info.twoPlayer)
        .set(Levels.LEVELS.SONG_ID, info.songId)
        .set(Levels.LEVELS.OBJECT_COUNT, info.objectCount)
        .set(Levels.LEVELS.REPLAY, info.replayString)
        .set(Levels.LEVELS.CAPACITY_STRING, info.capacityString)
        .set(Levels.LEVELS.DATA_FILENAME, dataFilename)
        .set(Levels.LEVELS.UPDATE_DATE, currentOffsetDateTime())
        .returning(Levels.LEVELS.LEVEL_ID)
        .awaitSingle().levelId ?: -1
    }

    @OptIn(ExperimentalUuidApi::class)
    suspend fun storeLevelData(levelData: String): String {
        val uuid = Uuid.generateV7()
        val filename = uuid.toString()

        val levelPath = levelBaseDir.resolve(filename)

        withContext(Dispatchers.IO) {
            levelPath.toFile().writeText(levelData)
        }

        return filename
    }

    data class SearchLevelData(
        val query: String,
        val type: SearchLevelType,
        val diff: Int?,
        val len: Int?,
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
        }
    }

    private fun buildSearchQuery(params: SearchLevelData, isCount: Boolean): SelectQuery<Record> {
        val query = database.dsl.selectQuery()
        query.addFrom(Levels.LEVELS)

        if (isCount) {
            query.addSelect(count(Levels.LEVELS.LEVEL_ID))
        } else {
            // beautiful fetch query
            query.addSelect(
                Levels.LEVELS.LEVEL_ID, Levels.LEVELS.NAME, Levels.LEVELS.DESCRIPTION,
                Levels.LEVELS.VERSION, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DIFFICULTY,
                Levels.LEVELS.DOWNLOADS, Levels.LEVELS.AUDIO_TRACK, Levels.LEVELS.GAME_VERSION,
                Levels.LEVELS.LIKES, Levels.LEVELS.STARS, Levels.LEVELS.RATING,
                Levels.LEVELS.PASSWORD, Levels.LEVELS.UPLOAD_DATE, Levels.LEVELS.UPDATE_DATE,
                Levels.LEVELS.ORIGINAL, Levels.LEVELS.TWO_PLAYER, Levels.LEVELS.SONG_ID,
                Levels.LEVELS.OBJECT_COUNT, Levels.LEVELS.DIFFICULTY_DEMON, Levels.LEVELS.DIFFICULTY_AUTO,
                Songs.SONGS.TITLE, Songs.SONGS.ARTIST_ID, Songs.SONGS.ARTIST_NAME,
                Songs.SONGS.SIZE, Songs.SONGS.VIDEO, Songs.SONGS.ARTIST_YOUTUBE,
                Songs.SONGS.DOWNLOAD,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.NAME
            )
        }

        query.addConditions(Levels.LEVELS.GAME_VERSION.lessOrEqual(params.gameVersion))

        if (params.epic || params.type == SearchLevelType.SUPER) {
            query.addConditions(Levels.LEVELS.RATING.greaterThan(1))
        } else if (params.featured || params.type == SearchLevelType.FEATURED) {
            query.addConditions(Levels.LEVELS.RATING.greaterThan(0))
        }

        if (params.original) {
            query.addConditions(Levels.LEVELS.ORIGINAL.notEqual(0))
        }

        var handleUnlisted = false
        if (params.query.isNotEmpty()) {
            when (params.type) {
                SearchLevelType.SEARCH_STRING -> {
                    val possibleId = params.query.toIntOrNull()
                    if (possibleId != null) {
                        query.addConditions(Levels.LEVELS.NAME.like("${params.query}%")
                            .or(Levels.LEVELS.LEVEL_ID.equal(possibleId)))

                        // show unlisted iff the id matches
                        query.addConditions(Levels.LEVELS.UNLISTED.eq(false)
                            .or(Levels.LEVELS.LEVEL_ID.eq(possibleId))
                            .takeIf { params.currentUser != null }
                                ?.or(Levels.LEVELS.AUTHOR_ID.eq(params.currentUser))
                        )

                        handleUnlisted = true
                    } else {
                        query.addConditions(Levels.LEVELS.NAME.like("${params.query}%"))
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
            query.addConditions(Levels.LEVELS.UNLISTED.eq(false)
                .takeIf { params.currentUser != null }
                ?.or(Levels.LEVELS.AUTHOR_ID.eq(params.currentUser))
            )
        }

        if (params.twoPlayer) {
            query.addConditions(Levels.LEVELS.TWO_PLAYER.eq(true))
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

        if (params.audioTrack != null) {
            if (params.customSong) {
                query.addConditions(Levels.LEVELS.SONG_ID.equal(params.audioTrack))
            } else {
                query.addConditions(Levels.LEVELS.AUDIO_TRACK.equal(params.audioTrack - 1)
                    .and(Levels.LEVELS.SONG_ID.eq(inline(0))))
            }
        } else if (params.customSong) {
            query.addConditions(Levels.LEVELS.SONG_ID.notEqual(inline(0)))
        }

        if (!isCount) {
            query.addJoin(Songs.SONGS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.SONG_ID.eq(Songs.SONGS.SONG_ID))
            query.addJoin(Accounts.ACCOUNTS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.AUTHOR_ID.eq(Accounts.ACCOUNTS.USER_ID))
            query.addJoin(Users.USERS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.AUTHOR_ID.eq(Users.USERS.USER_ID))

            val total = 10 // gd is weird with this value, fix to 10 levels
            val offset = params.page * total

            when (params.type) {
                SearchLevelType.FEATURED, SearchLevelType.SUPER, SearchLevelType.AWARDED -> {
                    query.addOrderBy(Levels.LEVELS.RATE_DATE.desc(), Levels.LEVELS.UPLOAD_DATE.desc())
                }
                SearchLevelType.RECENT, SearchLevelType.USER_LEVELS -> {
                    query.addOrderBy(Levels.LEVELS.UPLOAD_DATE.desc())
                }
                SearchLevelType.MOST_DOWNLOADED -> {
                    query.addOrderBy(Levels.LEVELS.DOWNLOADS.desc())
                }
                SearchLevelType.MOST_LIKED -> {
                    query.addOrderBy(Levels.LEVELS.LIKES.desc())
                }
                else -> {}
            }

            query.addOffset(offset)
            query.addLimit(total)
        }

        return query
    }

    data class LevelsResponse(
        val levels: List<GJLevel>,
        val songs: List<GJSong>,
        val users: List<Triple<Int, String, Int?>>,
        val count: Int,
    )

    suspend fun searchLevels(params: SearchLevelData): LevelsResponse {
        val totalCount = buildSearchQuery(params, true)
            .awaitSingle().get(0, Int::class.java)

        if (totalCount == 0) {
            return LevelsResponse(
                levels = emptyList(),
                songs = emptyList(),
                users = emptyList(),
                count = 0
            )
        }

        val records = buildSearchQuery(params, false)

        val levels = mutableListOf<GJLevel>()
        val songs = mutableMapOf<Int, GJSong>()
        val users = mutableMapOf<Int, Triple<Int, String, Int?>>()

        for (record in records) {
            // evil db -> record mapping logic
            val chosenDifficulty = record.getValue(Levels.LEVELS.DIFFICULTY)!!
            val epic = if ((record.getValue(Levels.LEVELS.RATING) ?: 0) >= 2) 1 else 0
            val featureScore = if (epic > 0) EPIC_FEATURE_SCORE else record.getValue(Levels.LEVELS.RATING)!!

            val levelData = GJLevel(
                id = record.getValue(Levels.LEVELS.LEVEL_ID)!!,
                name = record.getValue(Levels.LEVELS.NAME)!!,
                description = record.getValue(Levels.LEVELS.DESCRIPTION)!!,
                levelData = null,
                version = record.getValue(Levels.LEVELS.VERSION)!!,
                authorId = record.getValue(Levels.LEVELS.AUTHOR_ID)!!,
                difficultyCount = 10,
                difficultySum = chosenDifficulty * 10,
                downloads = record.getValue(Levels.LEVELS.DOWNLOADS)!!,
                audioTrack = record.getValue(Levels.LEVELS.AUDIO_TRACK)!!,
                gameVersion = record.getValue(Levels.LEVELS.GAME_VERSION)!!,
                likes = record.getValue(Levels.LEVELS.LIKES)!!,
                demon = record.getValue(Levels.LEVELS.DIFFICULTY_DEMON)!!,
                stars = record.getValue(Levels.LEVELS.STARS)!!,
                featureScore = featureScore,
                auto = record.getValue(Levels.LEVELS.DIFFICULTY_AUTO)!!,
                replay = null,
                password = record.getValue(Levels.LEVELS.PASSWORD)!!,
                uploadDate = record.getValue(Levels.LEVELS.UPLOAD_DATE)?.let { formatDate(it) },
                updateDate = record.getValue(Levels.LEVELS.UPDATE_DATE)?.let { formatDate(it) },
                originalId = record.getValue(Levels.LEVELS.ORIGINAL)!!,
                twoPlayer = record.getValue(Levels.LEVELS.TWO_PLAYER)!!,
                songId = record.getValue(Levels.LEVELS.SONG_ID)!!,
                capacityString = null,
                epic = epic,
                objects = record.getValue(Levels.LEVELS.OBJECT_COUNT)!!
            )

            levels.add(levelData)

            val songTitle = record.getValue(Songs.SONGS.TITLE)
            if (levelData.songId != 0 && !songs.contains(levelData.songId) && songTitle != null) {
                val songData = GJSong(
                    id = levelData.songId,
                    title = songTitle,
                    artistId = record.getValue(Songs.SONGS.ARTIST_ID)!!,
                    artistName = record.getValue(Songs.SONGS.ARTIST_NAME)!!,
                    size = record.getValue(Songs.SONGS.SIZE)!!.toFloat(),
                    youtube = record.getValue(Songs.SONGS.VIDEO),
                    artistYoutube = record.getValue(Songs.SONGS.ARTIST_YOUTUBE),
                    artistApproved = true,
                    priority = 0,
                    download = record.getValue(Songs.SONGS.DOWNLOAD)!!
                )

                songs[levelData.songId] = songData
            }

            if (!users.contains(levelData.authorId)) {
                val accountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)
                val userName = record.getValue(Users.USERS.NAME)!!

                users[levelData.authorId] = Triple(levelData.authorId, userName, accountId)
            }
        }

        return LevelsResponse(
            levels,
            songs.values.toList(),
            users.values.toList(),
            totalCount
        )
    }

    private suspend fun getLevelData(filename: String): String {
        val levelPath = levelBaseDir.resolve(filename)
        return withContext(Dispatchers.IO) {
            levelPath.readText()
        }
    }

    suspend fun downloadLevel(id: Int): GJLevel? {
        val levelRecord = database.dsl.selectFrom(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(id))
            .awaitFirstOrNull() ?: return null

        val chosenDifficulty = levelRecord.difficulty ?: 0
        val levelData = getLevelData(levelRecord.dataFilename)

        // map to gjlevel

        val epic = if ((levelRecord.rating ?: 0) >= 2) 1 else 0
        val featureScore = if (epic > 0) EPIC_FEATURE_SCORE
            else levelRecord.rating ?: 0

        return GJLevel(
            id = levelRecord.levelId ?: id,
            name = levelRecord.name,
            description = levelRecord.description ?: "",
            levelData = levelData,
            version = levelRecord.version ?: 1,
            authorId = levelRecord.authorId,
            difficultyCount = 10,
            difficultySum = chosenDifficulty * 10,
            downloads = levelRecord.downloads ?: 0,
            audioTrack = levelRecord.audioTrack,
            gameVersion = levelRecord.gameVersion,
            likes = levelRecord.likes ?: 0,
            demon = levelRecord.difficultyDemon ?: false,
            stars = levelRecord.stars ?: 0,
            featureScore = featureScore,
            auto = levelRecord.difficultyAuto ?: false,
            replay = levelRecord.replay,
            password = levelRecord.password ?: 0,
            uploadDate = levelRecord.uploadDate?.let { formatDate(it) },
            updateDate = levelRecord.updateDate?.let { formatDate(it) },
            originalId = levelRecord.original ?: 0,
            twoPlayer = levelRecord.twoPlayer,
            songId = levelRecord.songId,
            capacityString = levelRecord.capacityString,
            epic = epic,
            objects = levelRecord.objectCount
        )
    }

    data class MapPacksResponse(
        val packs: List<GJMapPack>,
        val offset: Int,
        val count: Int,
    )

    fun getAllMapPacks(): MapPacksResponse {
        val packRecords = database.dsl.selectFrom(MapPacks.MAP_PACKS).map {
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

    suspend fun getMapPacks(page: Int): MapPacksResponse {
        val packRecords = database.dsl.selectFrom(MapPacks.MAP_PACKS)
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

        val packCount = database.dsl.selectCount()
            .from(MapPacks.MAP_PACKS)
            .awaitSingle().value1()

        return MapPacksResponse(packRecords, page * 10, packCount)
    }
}
