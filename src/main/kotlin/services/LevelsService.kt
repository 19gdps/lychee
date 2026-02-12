package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import dev.xyze.lychee.gd.models.GJSong
import dev.xyze.lychee.gd.models.GJLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Users
import java.nio.file.Path
import org.jooq.impl.DSL.*
import org.jooq.*
import kotlin.io.path.readText
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private fun formatDate(time: OffsetDateTime): String {
    val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH,mm,ss");
    return fmt.format(time)
}

class LevelsService(val database: DatabaseManager, val levelBaseDir: Path) {
    data class UploadLevelData(
        val name: String, val description: String, val version: Int, val length: Int,
        val audioTrack: Int, val gameVersion: Int, val auto: Boolean, val password: Int,
        val original: Int, val twoPlayer: Boolean, val songId: Int, val objectCount: Int,
        val replayString: String, val capacityString: String?
    )

    suspend fun uploadLevel(info: UploadLevelData, authorId: Int, dataFilename: String): Int {
        return withContext(Dispatchers.IO) {
            // this probably generates some really large query but that's okay
            database.dsl.insertInto(Levels.LEVELS,
                Levels.LEVELS.LEVEL_NAME, Levels.LEVELS.LEVEL_DESCRIPTION, Levels.LEVELS.LEVEL_AUTHOR_ID,
                Levels.LEVELS.LEVEL_VERSION, Levels.LEVELS.LEVEL_LENGTH, Levels.LEVELS.LEVEL_AUDIO_TRACK,
                Levels.LEVELS.LEVEL_GAME_VERSION, Levels.LEVELS.LEVEL_AUTO, Levels.LEVELS.LEVEL_PASSWORD,
                Levels.LEVELS.LEVEL_ORIGINAL, Levels.LEVELS.LEVEL_TWO_PLAYER, Levels.LEVELS.LEVEL_SONG_ID,
                Levels.LEVELS.LEVEL_OBJECT_COUNT, Levels.LEVELS.LEVEL_REPLAY,
                Levels.LEVELS.LEVEL_CAPACITY_STRING, Levels.LEVELS.LEVEL_DATA_FILENAME
            ).values(
                info.name, info.description, authorId, info.version, info.length, info.audioTrack,
                info.gameVersion, info.auto, info.password, info.original, info.twoPlayer, info.songId,
                info.objectCount, info.replayString, info.capacityString, dataFilename
            )
            .onConflict(Levels.LEVELS.LEVEL_NAME, Levels.LEVELS.LEVEL_AUTHOR_ID)
            .doUpdate()
            .set(Levels.LEVELS.LEVEL_DESCRIPTION, info.description)
            .set(Levels.LEVELS.LEVEL_VERSION, info.version)
            .set(Levels.LEVELS.LEVEL_LENGTH, info.length)
            .set(Levels.LEVELS.LEVEL_AUDIO_TRACK, info.audioTrack)
            .set(Levels.LEVELS.LEVEL_GAME_VERSION, info.gameVersion)
            .set(Levels.LEVELS.LEVEL_AUTO, info.auto)
            .set(Levels.LEVELS.LEVEL_PASSWORD, info.password)
            .set(Levels.LEVELS.LEVEL_ORIGINAL, info.original)
            .set(Levels.LEVELS.LEVEL_TWO_PLAYER, info.twoPlayer)
            .set(Levels.LEVELS.LEVEL_SONG_ID, info.songId)
            .set(Levels.LEVELS.LEVEL_OBJECT_COUNT, info.objectCount)
            .set(Levels.LEVELS.LEVEL_REPLAY, info.replayString)
            .set(Levels.LEVELS.LEVEL_CAPACITY_STRING, info.capacityString)
            .set(Levels.LEVELS.LEVEL_DATA_FILENAME, dataFilename)
            .set(Levels.LEVELS.LEVEL_UPDATE_DATE, currentOffsetDateTime())
            .returning(Levels.LEVELS.LEVEL_ID)
            .fetchSingle().levelId ?: -1
        }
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
        val type: Int,
        val diff: Int?,
        val len: Int?,
        val page: Int,
        val total: Int,
        val uncompleted: Boolean,
        val featured: Boolean,
        val original: Boolean,
        val twoPlayer: Boolean,
        val gameVersion: Int,
        val noStar: Boolean,
        val star: Boolean,
        val audioTrack: Int?,
        val customSong: Boolean,
        val completedLevels: List<Int>?,
    )

    private fun buildSearchQuery(params: SearchLevelData, isCount: Boolean): SelectQuery<Record> {
        val query = database.dsl.selectQuery()
        query.addFrom(Levels.LEVELS)

        if (isCount) {
            query.addSelect(count(Levels.LEVELS.LEVEL_ID))
        } else {
            // beautiful fetch query
            query.addSelect(
                Levels.LEVELS.LEVEL_ID, Levels.LEVELS.LEVEL_NAME, Levels.LEVELS.LEVEL_DESCRIPTION,
                Levels.LEVELS.LEVEL_VERSION, Levels.LEVELS.LEVEL_AUTHOR_ID, Levels.LEVELS.LEVEL_DIFFICULTY,
                Levels.LEVELS.LEVEL_DOWNLOADS, Levels.LEVELS.LEVEL_AUDIO_TRACK, Levels.LEVELS.LEVEL_GAME_VERSION,
                Levels.LEVELS.LEVEL_LIKES, Levels.LEVELS.LEVEL_STARS, Levels.LEVELS.LEVEL_RATING,
                Levels.LEVELS.LEVEL_PASSWORD, Levels.LEVELS.LEVEL_UPLOAD_DATE, Levels.LEVELS.LEVEL_UPDATE_DATE,
                Levels.LEVELS.LEVEL_ORIGINAL, Levels.LEVELS.LEVEL_TWO_PLAYER, Levels.LEVELS.LEVEL_SONG_ID,
                Levels.LEVELS.LEVEL_EPIC, Levels.LEVELS.LEVEL_OBJECT_COUNT, Levels.LEVELS.LEVEL_DIFFICULTY_DEMON,
                Levels.LEVELS.LEVEL_DIFFICULTY_AUTO,
                Songs.SONGS.SONG_TITLE, Songs.SONGS.SONG_ARTIST_ID, Songs.SONGS.SONG_ARTIST_NAME,
                Songs.SONGS.SONG_SIZE, Songs.SONGS.SONG_VIDEO, Songs.SONGS.SONG_ARTIST_YOUTUBE,
                Songs.SONGS.SONG_DOWNLOAD,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.USER_NAME
            )
        }

        query.addConditions(Levels.LEVELS.LEVEL_GAME_VERSION.lessOrEqual(params.gameVersion))

        if (params.featured) {
            query.addConditions(Levels.LEVELS.LEVEL_RATING.greaterThan(0))
        }

        if (params.original) {
            query.addConditions(Levels.LEVELS.LEVEL_ORIGINAL.notEqual(0))
        }

        if (params.query.isNotEmpty()) {
            val possibleId = params.query.toIntOrNull()
            query.addConditions(Levels.LEVELS.LEVEL_NAME.like("${params.query}%"))
                .takeIf { possibleId != null }
                ?.apply {
                    or(Levels.LEVELS.LEVEL_ID.equal(possibleId))
                }
        }

        if (params.twoPlayer) {
            query.addConditions(Levels.LEVELS.LEVEL_TWO_PLAYER.eq(true))
        }

        if (params.noStar) {
            query.addConditions(Levels.LEVELS.LEVEL_STARS.eq(0))
        }

        if (params.star) {
            query.addConditions(Levels.LEVELS.LEVEL_STARS.notEqual(0))
        }

        if (params.uncompleted && params.completedLevels != null) {
            query.addConditions(Levels.LEVELS.LEVEL_ID.notIn(params.completedLevels))
        }

        if (params.audioTrack != null) {
            if (params.customSong) {
                query.addConditions(Levels.LEVELS.LEVEL_SONG_ID.equal(params.audioTrack))
            } else {
                query.addConditions(Levels.LEVELS.LEVEL_AUDIO_TRACK.equal(params.audioTrack))
            }
        } else if (params.customSong) {
            query.addConditions(Levels.LEVELS.LEVEL_SONG_ID.notEqual(0))
        }

        if (!isCount) {
            query.addJoin(Songs.SONGS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.LEVEL_SONG_ID.eq(Songs.SONGS.SONG_ID))
            query.addJoin(Accounts.ACCOUNTS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.LEVEL_AUTHOR_ID.eq(Accounts.ACCOUNTS.ACCOUNT_USER_ID))
            query.addJoin(Users.USERS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.LEVEL_AUTHOR_ID.eq(Users.USERS.USER_ID))

            val total = 10 // gd is weird with this value, fix to 10 levels
            val offset = params.page * total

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
        val totalCount = withContext(Dispatchers.IO) {
            val countQuery = buildSearchQuery(params, true)
            countQuery.fetchOne(0, Int::class.java) ?: 0
        }

        if (totalCount == 0) {
            return LevelsResponse(
                levels = emptyList(),
                songs = emptyList(),
                users = emptyList(),
                count = 0
            )
        }

        val records = withContext(Dispatchers.IO) {
            val query = buildSearchQuery(params, false)
            query.fetch()
        }

        val levels = mutableListOf<GJLevel>()
        val songs = mutableMapOf<Int, GJSong>()
        val users = mutableMapOf<Int, Triple<Int, String, Int?>>()

        for (record in records) {
            // evil db -> record mapping logic
            val chosenDifficulty = record.getValue(Levels.LEVELS.LEVEL_DIFFICULTY)!!
            val levelData = GJLevel(
                id = record.getValue(Levels.LEVELS.LEVEL_ID)!!,
                name = record.getValue(Levels.LEVELS.LEVEL_NAME)!!,
                description = record.getValue(Levels.LEVELS.LEVEL_DESCRIPTION)!!,
                levelData = null,
                version = record.getValue(Levels.LEVELS.LEVEL_VERSION)!!,
                authorId = record.getValue(Levels.LEVELS.LEVEL_AUTHOR_ID)!!,
                difficultyCount = 10,
                difficultySum = chosenDifficulty * 10,
                downloads = record.getValue(Levels.LEVELS.LEVEL_DOWNLOADS)!!,
                audioTrack = record.getValue(Levels.LEVELS.LEVEL_AUDIO_TRACK)!!,
                gameVersion = record.getValue(Levels.LEVELS.LEVEL_GAME_VERSION)!!,
                likes = record.getValue(Levels.LEVELS.LEVEL_LIKES)!!,
                demon = record.getValue(Levels.LEVELS.LEVEL_DIFFICULTY_DEMON)!!,
                stars = record.getValue(Levels.LEVELS.LEVEL_STARS)!!,
                featureScore = record.getValue(Levels.LEVELS.LEVEL_RATING)!!,
                auto = record.getValue(Levels.LEVELS.LEVEL_DIFFICULTY_AUTO)!!,
                replay = null,
                password = record.getValue(Levels.LEVELS.LEVEL_PASSWORD)!!,
                uploadDate = record.getValue(Levels.LEVELS.LEVEL_UPLOAD_DATE)?.let { formatDate(it) },
                updateDate = record.getValue(Levels.LEVELS.LEVEL_UPDATE_DATE)?.let { formatDate(it) },
                originalId = record.getValue(Levels.LEVELS.LEVEL_ORIGINAL)!!,
                twoPlayer = record.getValue(Levels.LEVELS.LEVEL_TWO_PLAYER)!!,
                songId = record.getValue(Levels.LEVELS.LEVEL_SONG_ID)!!,
                capacityString = null,
                epic = record.getValue(Levels.LEVELS.LEVEL_EPIC)!!,
                objects = record.getValue(Levels.LEVELS.LEVEL_OBJECT_COUNT)!!
            )

            levels.add(levelData)

            val songTitle = record.getValue(Songs.SONGS.SONG_TITLE)
            if (levelData.songId != 0 && !songs.contains(levelData.songId) && songTitle != null) {
                val songData = GJSong(
                    id = levelData.songId,
                    title = songTitle,
                    artistId = record.getValue(Songs.SONGS.SONG_ARTIST_ID)!!,
                    artistName = record.getValue(Songs.SONGS.SONG_ARTIST_NAME)!!,
                    size = record.getValue(Songs.SONGS.SONG_SIZE)!!.toFloat(),
                    youtube = record.getValue(Songs.SONGS.SONG_VIDEO),
                    artistYoutube = record.getValue(Songs.SONGS.SONG_ARTIST_YOUTUBE),
                    artistApproved = true,
                    priority = 0,
                    download = record.getValue(Songs.SONGS.SONG_DOWNLOAD)!!
                )

                songs[levelData.songId] = songData
            }

            if (!users.contains(levelData.authorId)) {
                val accountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)
                val userName = record.getValue(Users.USERS.USER_NAME)!!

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
        val levelRecord = withContext(Dispatchers.IO) {
            database.dsl.selectFrom(Levels.LEVELS).where(Levels.LEVELS.LEVEL_ID.eq(id)).fetchOne()
        } ?: return null
        val chosenDifficulty = levelRecord.levelDifficulty ?: 0
        val levelData = getLevelData(levelRecord.levelDataFilename)

        // map to gjlevel
        return GJLevel(
            id = levelRecord.levelId ?: id,
            name = levelRecord.levelName,
            description = levelRecord.levelDescription ?: "",
            levelData = levelData,
            version = levelRecord.levelVersion ?: 1,
            authorId = levelRecord.levelAuthorId,
            difficultyCount = 10,
            difficultySum = chosenDifficulty * 10,
            downloads = levelRecord.levelDownloads ?: 0,
            audioTrack = levelRecord.levelAudioTrack,
            gameVersion = levelRecord.levelGameVersion,
            likes = levelRecord.levelLikes ?: 0,
            demon = levelRecord.levelDifficultyDemon ?: false,
            stars = levelRecord.levelStars ?: 0,
            featureScore = levelRecord.levelRating ?: 0,
            auto = levelRecord.levelDifficultyAuto ?: false,
            replay = levelRecord.levelReplay,
            password = levelRecord.levelPassword ?: 0,
            uploadDate = levelRecord.levelUploadDate?.let { formatDate(it) },
            updateDate = levelRecord.levelUpdateDate?.let { formatDate(it) },
            originalId = levelRecord.levelOriginal ?: 0,
            twoPlayer = levelRecord.levelTwoPlayer,
            songId = levelRecord.levelSongId,
            capacityString = levelRecord.levelCapacityString,
            epic = levelRecord.levelEpic ?: 0,
            objects = levelRecord.levelObjectCount
        )
    }
}
