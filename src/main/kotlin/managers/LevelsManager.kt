package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.AdvancedLevelSort
import dev.xyze.lychee.api.models.ApiLevel
import dev.xyze.lychee.api.models.ApiLevelData
import dev.xyze.lychee.api.models.ApiLevelUser
import dev.xyze.lychee.api.models.ApiMapPack
import dev.xyze.lychee.api.models.ApiSong
import dev.xyze.lychee.api.models.DifficultyType
import dev.xyze.lychee.api.models.LengthType
import dev.xyze.lychee.api.models.Paginated
import dev.xyze.lychee.format.decodeFromGJFormat
import dev.xyze.lychee.gd.models.GJLevel
import dev.xyze.lychee.utils.WordFilter
import dev.xyze.lychee.utils.commands.BaseCommand
import dev.xyze.lychee.utils.commands.CommandUserInfo
import io.ktor.client.call.body
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.url
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.parameters
import io.ktor.http.userAgent
import io.ktor.util.network.UnresolvedAddressException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.jooq.Condition
import org.jooq.JoinType
import org.jooq.Operator
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.impl.DSL.inline
import org.jooq.lychee.enums.ActionTypes
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Actions
import org.jooq.lychee.tables.LevelData
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.MapPacks
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.InetAddress
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.math.max
import kotlin.math.min
import kotlin.text.toIntOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

const val MAIN_LEVEL_DEMONS = 3
const val MAIN_LEVEL_STARS = 15*25 // we don't care that much about being exact
const val MAIN_LEVEL_COINS = 90

object LevelsManager {
    val registeredCommands: MutableMap<String, BaseCommand> = mutableMapOf()

    data class UploadLevelData(
        val name: String, val description: String, val version: Int, val length: Int,
        val audioTrack: Int, val gameVersion: Int, val auto: Boolean, val password: Int,
        val original: Int, val twoPlayer: Boolean, val songId: Int, val objectCount: Int,
        val replayString: String, val capacityString: String?, val uploadIp: InetAddress,
    )

    context(application: ApplicationData)
    suspend fun createLevelData(info: UploadLevelData, levelId: Int, dataFilename: String, levelHash: String): UUID? {
        application.dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.ABANDONED_SINCE, DSL.currentOffsetDateTime())
            .where(
                LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull
                .and(LevelData.LEVEL_DATA.LEVEL_ID.eq(levelId)))
            .awaitFirstOrNull()

        return application.dsl.insertInto(
            LevelData.LEVEL_DATA,
            LevelData.LEVEL_DATA.LEVEL_ID, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
            LevelData.LEVEL_DATA.VERSION, LevelData.LEVEL_DATA.LENGTH, LevelData.LEVEL_DATA.AUDIO_TRACK,
            LevelData.LEVEL_DATA.GAME_VERSION, LevelData.LEVEL_DATA.AUTO, LevelData.LEVEL_DATA.PASSWORD,
            LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER, LevelData.LEVEL_DATA.SONG_ID,
            LevelData.LEVEL_DATA.OBJECT_COUNT, LevelData.LEVEL_DATA.REPLAY, LevelData.LEVEL_DATA.DATA_HASH,
            LevelData.LEVEL_DATA.CAPACITY_STRING, LevelData.LEVEL_DATA.DATA_FILENAME
        ).values(
            levelId, info.name, info.description,
            info.version, info.length, info.audioTrack,
            info.gameVersion, info.auto, info.password,
            info.original, info.twoPlayer, info.songId,
            info.objectCount, info.replayString, levelHash,
            info.capacityString, dataFilename
        ).returning(LevelData.LEVEL_DATA.DATA_ID).awaitSingle().dataId
    }

    context(applicationData: ApplicationData)
    suspend fun uploadLevel(
        info: UploadLevelData,
        accountId: Int?,
        authorId: Int,
        dataFilename: String,
        levelHash: String,
        reupload: Boolean = false,
    ): Int = applicationData.withTransactionContext {
        val application = contextOf<ApplicationData>()

        val possibleLevel = application.dsl.select(Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.DATA_ID)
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

        if (possibleLevel != null && !reupload) {
            val levelId = possibleLevel.value1()!!
            val oldDataId = possibleLevel.value2()!!

            val dataId = createLevelData(info, levelId, dataFilename, levelHash)!!

            application.analyticsRegistry?.counter("user.stats", "type", "level_update")?.increment()

            ActionsManager.insertLevelUpdate(
                ActionsManager.ActionsUserIdentifier(
                    accountId = accountId,
                    userId = authorId,
                    ip = info.uploadIp
                ), levelId, oldDataId, dataId
            )

            levelId
        } else {
            val levelId = application.dsl.insertInto(
                Levels.LEVELS,
                Levels.LEVELS.AUTHOR_ID,
                Levels.LEVELS.REUPLOAD
            ).values(authorId, reupload)
                .returning(Levels.LEVELS.LEVEL_ID)
                .awaitSingle().levelId!!

            val dataId = createLevelData(info, levelId, dataFilename, levelHash)!!

            application.analyticsRegistry?.counter("user.stats", "type", "level_upload")?.increment()

            ActionsManager.insertLevelUpload(
                ActionsManager.ActionsUserIdentifier(
                    accountId = accountId,
                    userId = authorId,
                    ip = info.uploadIp
                ), levelId, dataId
            )

            levelId
        }
    }

    context(application: ApplicationData)
    suspend fun hasUploadedInPastMinute(userId: Int, ip: InetAddress): Boolean {
        val inet = Inet.inet(ip)
        val targetTime = OffsetDateTime.now().minusMinutes(1)

        return application.dsl.select(
            DSL.exists(
                DSL.selectOne()
                    .from(Actions.ACTIONS)
                        .where(Actions.ACTIONS.TYPE.eq(ActionTypes.LEVEL_UPLOAD))
                    .and(Actions.ACTIONS.BY_USER.eq(userId)
                        .or(Actions.ACTIONS.IP.eq(inet)))
                    .and(Actions.ACTIONS.TIMESTAMP.greaterThan(targetTime))
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun uploadedInPastDay(userId: Int, ip: InetAddress): Int {
        val inet = Inet.inet(ip)
        val targetTime = OffsetDateTime.now().minusHours(24)

        return application.dsl.selectCount()
            .from(Actions.ACTIONS)
            .where(Actions.ACTIONS.TYPE.eq(ActionTypes.LEVEL_UPLOAD))
            .and(Actions.ACTIONS.BY_USER.eq(userId)
                .or(Actions.ACTIONS.IP.eq(inet)))
            .and(Actions.ACTIONS.TIMESTAMP.greaterThan(targetTime))
            .awaitSingle().value1()
    }

    @OptIn(ExperimentalUuidApi::class)
    context(application: ApplicationData)
    suspend fun storeLevelData(levelData: String): String {
        val uuid = Uuid.generateV7()
        val filename = uuid.toString()

        val levelPath = application.levelsDirectory.resolve(filename)

        withContext(Dispatchers.IO) {
            levelPath.toFile().writeText(levelData)
        }

        return filename
    }

    @Serializable
    data class AdvancedSearchLevelData(
        val byUsers: List<Int>? = null,
        val byAccounts: List<Int>? = null,
        val startsWith: String? = null,
        val contains: String? = null,
        val difficulties: List<DifficultyType>? = null,
        val lengths: List<LengthType>? = null,
        val idsIn: List<Int>? = null,
        val idsNotIn: List<Int>? = null,
        val ratingMin: Int? = null,
        val ratingMax: Int? = null,
        val starsMin: Int? = null,
        val starsMax: Int? = null,
        val objectCountMin: Int? = null,
        val objectCountMax: Int? = null,
        val originalId: Int? = null,
        val twoPlayer: Boolean? = null,
        val gameVersionMin: Int? = null,
        val gameVersionMax: Int? = null,
        val audioTrack: Int? = null,
        val songIdsIn: List<Int>? = null,
        val artistIdsIn: List<Int>? = null,
        val customSong: Boolean? = null,
        val noCreatorPoints: Boolean? = null,
        val reuploaded: Boolean? = null,
        val idMin: Int? = null,
        val idMax: Int? = null,
        val sent: Boolean? = null,
        val reported: Boolean? = null,
        val createdMin: Instant? = null,
        val createdMax: Instant? = null,
        val updatedMin: Instant? = null,
        val updatedMax: Instant? = null,
        val userPointsMin: Int? = null,
        val userPointsMax: Int? = null,
        val matchId: Int? = null,
        val unlisted: Boolean? = null,

        val sort: AdvancedLevelSort = AdvancedLevelSort.UPLOADED,
        val reverseSort: Boolean = false,
        val page: Int = 0,
        val total: Int = 25,

        // internal field that should require auth to set
        @Transient
        val unlistedBypassUser: Int? = null,
    )

    class AdvancedSearchLevelDataBuilder {
        var byUsers: List<Int>? = null
        var byAccounts: List<Int>? = null
        var startsWith: String? = null
        var contains: String? = null
        var difficulties: List<DifficultyType>? = null
        var lengths: List<LengthType>? = null
        var idsIn: List<Int>? = null
        var idsNotIn: List<Int>? = null
        var ratingMin: Int? = null
        var ratingMax: Int? = null
        var starsMin: Int? = null
        var starsMax: Int? = null
        var objectCountMin: Int? = null
        var objectCountMax: Int? = null
        var originalId: Int? = null
        var twoPlayer: Boolean? = null
        var gameVersionMin: Int? = null
        var gameVersionMax: Int? = null
        var audioTrack: Int? = null
        var songIdsIn: List<Int>? = null
        var artistIdsIn: List<Int>? = null
        var customSong: Boolean? = null
        var noCreatorPoints: Boolean? = null
        var reuploaded: Boolean? = null
        var idMin: Int? = null
        var idMax: Int? = null
        var sent: Boolean? = null
        var reported: Boolean? = null
        var createdMin: Instant? = null
        var createdMax: Instant? = null
        var updatedMin: Instant? = null
        var updatedMax: Instant? = null
        val userPointsMin: Int? = null
        val userPointsMax: Int? = null
        var sort: AdvancedLevelSort = AdvancedLevelSort.UPLOADED
        var reverseSort: Boolean = false

        var matchId: Int? = null
        var unlistedBypassUser: Int? = null
        var unlisted: Boolean? = null
        var page: Int = 0
        var total: Int = 10

        fun build() = AdvancedSearchLevelData(
            byUsers = byUsers,
            byAccounts = byAccounts,
            startsWith = startsWith,
            contains = contains,
            difficulties = difficulties,
            lengths = lengths,
            idsIn = idsIn,
            idsNotIn = idsNotIn,
            ratingMin = ratingMin,
            ratingMax = ratingMax,
            starsMin = starsMin,
            starsMax = starsMax,
            objectCountMin = objectCountMin,
            objectCountMax = objectCountMax,
            originalId = originalId,
            twoPlayer = twoPlayer,
            gameVersionMin = gameVersionMin,
            gameVersionMax = gameVersionMax,
            audioTrack = audioTrack,
            songIdsIn = songIdsIn,
            artistIdsIn = artistIdsIn,
            customSong = customSong,
            noCreatorPoints = noCreatorPoints,
            reuploaded = reuploaded,
            idMin = idMin,
            idMax = idMax,
            sent = sent,
            reported = reported,
            createdMin = createdMin,
            createdMax = createdMax,
            updatedMin = updatedMin,
            updatedMax = updatedMax,
            userPointsMin = userPointsMin,
            userPointsMax = userPointsMax,
            sort = sort,
            reverseSort = reverseSort,

            matchId = matchId,
            unlistedBypassUser = unlistedBypassUser,
            unlisted = unlisted,
            page = page,
            total = total
        )

        companion object {
            fun builder(block: AdvancedSearchLevelDataBuilder.() -> Unit): AdvancedSearchLevelData {
                val obj = AdvancedSearchLevelDataBuilder()
                obj.block()
                return obj.build()
            }
        }
    }

    context(application: ApplicationData)
    private fun buildAdvancedSearchQuery(params: AdvancedSearchLevelData, isCount: Boolean): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Levels.LEVELS)

        // this must be first, as the song query relies on it
        query.addJoin(
            LevelData.LEVEL_DATA, LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))

        if (isCount) {
            query.addSelect(DSL.count(Levels.LEVELS.LEVEL_ID))
        } else {
            query.addSelect(
                Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
                LevelData.LEVEL_DATA.VERSION, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DIFFICULTY,
                Levels.LEVELS.DOWNLOADS, LevelData.LEVEL_DATA.AUDIO_TRACK, LevelData.LEVEL_DATA.GAME_VERSION,
                Levels.LEVELS.LIKES, Levels.LEVELS.STARS, Levels.LEVELS.RATING, Levels.LEVELS.REUPLOAD,
                LevelData.LEVEL_DATA.PASSWORD, Levels.LEVELS.UPLOAD_DATE, LevelData.LEVEL_DATA.CREATED_AT,
                LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER, LevelData.LEVEL_DATA.SONG_ID,
                LevelData.LEVEL_DATA.OBJECT_COUNT, Levels.LEVELS.DIFFICULTY_DEMON, Levels.LEVELS.DIFFICULTY_AUTO,
                LevelData.LEVEL_DATA.LENGTH, LevelData.LEVEL_DATA.DATA_ID,
                Songs.SONGS.TITLE, Songs.SONGS.ARTIST_ID, Songs.SONGS.ARTIST_NAME,
                Songs.SONGS.SIZE, Songs.SONGS.VIDEO, Songs.SONGS.ARTIST_YOUTUBE,
                Songs.SONGS.DOWNLOAD, Songs.SONGS.INGAME_SONG_SOURCE,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.NAME
            )
        }

        if (!isCount || !params.artistIdsIn.isNullOrEmpty()) {
            query.addJoin(
                Songs.SONGS, JoinType.LEFT_OUTER_JOIN, LevelData.LEVEL_DATA.SONG_ID.eq(
                    Songs.SONGS.SONG_ID))
        }

        if (!isCount || !params.byAccounts.isNullOrEmpty()) {
            query.addJoin(
                Accounts.ACCOUNTS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.AUTHOR_ID.eq(
                    Accounts.ACCOUNTS.USER_ID))
        }

        if (!isCount || params.userPointsMin != null || params.userPointsMax != null) {
            query.addJoin(Users.USERS, JoinType.LEFT_OUTER_JOIN, Levels.LEVELS.AUTHOR_ID.eq(Users.USERS.USER_ID))
        }

        var primarySearch: Condition = DSL.trueCondition()

        if (!params.byUsers.isNullOrEmpty()) {
            primarySearch = if (params.byUsers.size == 1) {
                primarySearch.and(Levels.LEVELS.AUTHOR_ID.eq(params.byUsers.first()))
            } else {
                primarySearch.and(Levels.LEVELS.AUTHOR_ID.eq(DSL.any(*params.byUsers.toTypedArray())))
            }
        }
        val searchingCurrentUser = params.byUsers?.size == 1 && params.byUsers.first() == params.unlistedBypassUser

        if (!params.byAccounts.isNullOrEmpty()) {
            primarySearch = if (params.byAccounts.size == 1) {
                primarySearch.and(Accounts.ACCOUNTS.ACCOUNT_ID.eq(params.byAccounts.first()))
            } else {
                primarySearch.and(Accounts.ACCOUNTS.ACCOUNT_ID.eq(DSL.any(*params.byAccounts.toTypedArray())))
            }
        }

        if (!params.startsWith.isNullOrEmpty()) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.NAME.startsWithIgnoreCase(params.startsWith))
        }

        if (!params.contains.isNullOrEmpty()) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.NAME.containsIgnoreCase(params.contains))
        }

        if (!params.difficulties.isNullOrEmpty()) {
            val difficultyQuery = params.difficulties.fold(DSL.falseCondition()) { search: Condition, difficulty ->
                val diffValues = difficulty.toGJValues()

                if (diffValues.auto) {
                    search.or(Levels.LEVELS.DIFFICULTY_AUTO.eq(true))
                } else if (diffValues.demon) {
                    search.or(Levels.LEVELS.DIFFICULTY_DEMON.eq(true))
                } else {
                    search.or(Levels.LEVELS.DIFFICULTY.eq(diffValues.difficulty)
                        .and(Levels.LEVELS.DIFFICULTY_AUTO.eq(false))
                        .and(Levels.LEVELS.DIFFICULTY_DEMON.eq(false))
                    )
                }
            }

            primarySearch = primarySearch.and(difficultyQuery)
        }

        if (!params.lengths.isNullOrEmpty()) {
            val lengthValues = params.lengths.map {
                it.toGJValue()
            }

            primarySearch =  if (lengthValues.size == 1) {
                primarySearch.and(LevelData.LEVEL_DATA.LENGTH.eq(lengthValues.first()))
            } else {
                primarySearch.and(LevelData.LEVEL_DATA.LENGTH.eq(DSL.any(*lengthValues.toTypedArray())))
            }
        }

        if (!params.idsIn.isNullOrEmpty()) {
            // checking with the query planner, = 1 item is searched slightly differently than = any in array
            primarySearch = if (params.idsIn.size == 1) {
                primarySearch.and(Levels.LEVELS.LEVEL_ID.eq(params.idsIn.first()))
            } else {
                primarySearch.and(Levels.LEVELS.LEVEL_ID.eq(
                    DSL.any(*params.idsIn.toTypedArray()))
                )
            }
        }

        if (!params.idsNotIn.isNullOrEmpty()) {
            primarySearch = if (params.idsNotIn.size == 1) {
                primarySearch.and(Levels.LEVELS.LEVEL_ID.notEqual(params.idsNotIn.first()))
            } else {
                primarySearch.and(Levels.LEVELS.LEVEL_ID.notEqual(
                    DSL.all(*params.idsNotIn.toTypedArray())
                ))
            }
        }

        if (params.ratingMin != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.RATING.ge(params.ratingMin))
        }

        if (params.ratingMax != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.RATING.le(params.ratingMax))
        }

        if (params.starsMin != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.STARS.ge(params.starsMin))
        }

        if (params.starsMax != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.STARS.le(params.starsMax))
        }

        if (params.objectCountMin != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.OBJECT_COUNT.ge(params.objectCountMin))
        }

        if (params.objectCountMax != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.OBJECT_COUNT.le(params.objectCountMax))
        }

        if (params.originalId != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.ORIGINAL.eq(params.originalId))
        }

        if (params.twoPlayer != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.TWO_PLAYER.eq(params.twoPlayer))
        }

        if (params.gameVersionMin != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.GAME_VERSION.ge(params.gameVersionMin))
        }

        if (params.gameVersionMax != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.GAME_VERSION.le(params.gameVersionMax))
        }

        if (params.audioTrack != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.AUDIO_TRACK.eq(params.audioTrack))
        }

        if (!params.songIdsIn.isNullOrEmpty()) {
            primarySearch = if (params.songIdsIn.size == 1) {
                primarySearch.and(LevelData.LEVEL_DATA.SONG_ID.eq(params.songIdsIn.first()))
            } else {
                primarySearch.and(LevelData.LEVEL_DATA.SONG_ID.eq(
                    DSL.any(*params.songIdsIn.toTypedArray()))
                )
            }
        }

        if (!params.artistIdsIn.isNullOrEmpty()) {
            primarySearch = if (params.artistIdsIn.size == 1) {
                primarySearch.and(Songs.SONGS.ARTIST_ID.eq(params.artistIdsIn.first()))
            } else {
                primarySearch.and(Songs.SONGS.ARTIST_ID.eq(
                    DSL.any(*params.artistIdsIn.toTypedArray()))
                )
            }
        }

        if (params.customSong == true) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.SONG_ID.ne(DSL.inline(0)))
        } else if (params.customSong == false) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.SONG_ID.eq(DSL.inline(0)))
        }

        if (params.noCreatorPoints != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.DISABLE_POINTS.eq(params.noCreatorPoints))
        }

        if (params.reuploaded != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.REUPLOAD.eq(params.reuploaded))
        }

        if (params.idMin != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.LEVEL_ID.ge(params.idMin))
        }

        if (params.idMax != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.LEVEL_ID.le(params.idMax))
        }

        if (params.reported != null) {
            primarySearch = if (params.reported) {
                primarySearch.and(Levels.LEVELS.LAST_REPORTED.isNotNull)
            } else {
                primarySearch.and(Levels.LEVELS.LAST_REPORTED.isNull)
            }
        }

        if (params.sent != null) {
            primarySearch = if (params.sent) {
                primarySearch.and(Levels.LEVELS.LAST_SENT.isNotNull)
            } else {
                primarySearch.and(Levels.LEVELS.LAST_SENT.isNull)
            }
        }

        if (params.createdMin != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.UPLOAD_DATE.ge(
                params.createdMin.toJavaInstant().atOffset(ZoneOffset.UTC))
            )
        }

        if (params.createdMax != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.UPLOAD_DATE.le(
                params.createdMax.toJavaInstant().atOffset(ZoneOffset.UTC))
            )
        }

        if (params.updatedMin != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.CREATED_AT.ge(
                params.updatedMin.toJavaInstant().atOffset(ZoneOffset.UTC))
            )
        }

        if (params.updatedMax != null) {
            primarySearch = primarySearch.and(LevelData.LEVEL_DATA.CREATED_AT.le(
                params.updatedMax.toJavaInstant().atOffset(ZoneOffset.UTC))
            )
        }

        if (params.userPointsMin != null) {
            primarySearch = primarySearch.and(Users.USERS.POINTS.ge(params.userPointsMin))
        }

        if (params.userPointsMax != null) {
            primarySearch = primarySearch.and(Users.USERS.POINTS.le(params.userPointsMax))
        }

        if (!searchingCurrentUser) {
            primarySearch = primarySearch.and(Levels.LEVELS.UNLISTED.eq(DSL.inline(false)))
        } else if (params.unlisted != null) {
            primarySearch = primarySearch.and(Levels.LEVELS.UNLISTED.eq(params.unlisted))
        }

        if (params.matchId != null) {
            primarySearch = primarySearch.or(Levels.LEVELS.LEVEL_ID.eq(params.matchId))
        }

        query.addConditions(Operator.OR, primarySearch)
        query.addConditions(Levels.LEVELS.SOFT_DELETED.isNull)

        if (!isCount) {
            val offset = params.page * params.total

            if (params.matchId != null) {
                query.addOrderBy(DSL.case_()
                    .`when`(Levels.LEVELS.LEVEL_ID.equal(params.matchId), DSL.inline(0))
                    .otherwise(DSL.inline(1)))
            }

            when (params.sort) {
                AdvancedLevelSort.RATED -> if (params.reverseSort)
                    query.addOrderBy(Levels.LEVELS.RATE_DATE.asc().nullsFirst())
                    else query.addOrderBy(Levels.LEVELS.RATE_DATE.desc().nullsLast())
                // already covered by level id sort
                AdvancedLevelSort.UPLOADED -> {}
                AdvancedLevelSort.DOWNLOADS -> if (params.reverseSort)
                    query.addOrderBy(Levels.LEVELS.DOWNLOADS.asc())
                    else query.addOrderBy(Levels.LEVELS.DOWNLOADS.desc())
                AdvancedLevelSort.LIKES -> if (params.reverseSort)
                    query.addOrderBy(Levels.LEVELS.LIKES.asc())
                    else query.addOrderBy(Levels.LEVELS.LIKES.desc())
                AdvancedLevelSort.REPORTED -> if (params.reverseSort)
                    query.addOrderBy(Levels.LEVELS.LAST_REPORTED.asc(), Levels.LEVELS.REPORT_COUNT.asc())
                    else query.addOrderBy(Levels.LEVELS.LAST_REPORTED.desc(), Levels.LEVELS.REPORT_COUNT.desc())
                AdvancedLevelSort.SENT -> if (params.reverseSort)
                    query.addOrderBy(Levels.LEVELS.LAST_SENT.asc())
                    else query.addOrderBy(Levels.LEVELS.LAST_SENT.desc())
                AdvancedLevelSort.UPDATED -> if (params.reverseSort)
                    query.addOrderBy(LevelData.LEVEL_DATA.CREATED_AT.asc())
                    else query.addOrderBy(LevelData.LEVEL_DATA.CREATED_AT.desc())
                AdvancedLevelSort.BY_LIST -> if (!params.idsIn.isNullOrEmpty()) {
                    // the database can handle more, but there's no use for higher counts
                    if (params.reverseSort)
                        query.addOrderBy(Levels.LEVELS.LEVEL_ID.sortDesc(params.idsIn.take(100)))
                    else query.addOrderBy(Levels.LEVELS.LEVEL_ID.sortAsc(params.idsIn.take(100)))
                }
                AdvancedLevelSort.RANDOM -> query.addOrderBy(DSL.rand().asc())
            }

            if (params.reverseSort) {
                query.addOrderBy(Levels.LEVELS.LEVEL_ID.asc())
            } else {
                query.addOrderBy(Levels.LEVELS.LEVEL_ID.desc())
            }

            query.addOffset(max(offset, 0))
            query.addLimit(params.total)
        }

        return query
    }

    context(_: ApplicationData)
    suspend fun searchLevelsAdvanced(params: AdvancedSearchLevelData): Paginated<ApiLevel> {
        val totalCount = buildAdvancedSearchQuery(params, true)
            .awaitSingle().get(0, Int::class.java)

        if (totalCount == 0) {
            return Paginated(emptyList(), 0)
        }

        val levels = buildAdvancedSearchQuery(params, false).map {
            mapApiLevelRecord(it)
        }

        return Paginated(levels, totalCount)
    }

    data class SearchLevelData(
        val query: String = "",
        val type: SearchLevelType = SearchLevelType.SEARCH_STRING,
        val diff: List<Int>? = null,
        val len: List<Int>? = null,
        val page: Int = 0,
        val total: Int = 10,
        val uncompleted: Boolean = false,
        val onlyCompleted: Boolean = false,
        val featured: Boolean = false,
        val epic: Boolean = false,
        val original: Boolean = false,
        val twoPlayer: Boolean = false,
        val gameVersion: Int = 19,
        val noStar: Boolean = false,
        val star: Boolean = false,
        val audioTrack: Int? = null,
        val customSong: Boolean = false,
        val completedLevels: List<Int>? = null,
        val followed: List<Int>? = null,

        val noCreatorPoints: Boolean = false,
        val noReupload: Boolean = false,
        val currentUser: Int? = null,
        val count: Int = 10,
    )

    enum class SearchLevelType {
        SEARCH_STRING, MOST_DOWNLOADED, MOST_LIKED,
        TRENDING, RECENT, USER_LEVELS, FEATURED, MAGIC, MAP_PACK,
        AWARDED, FOLLOWED, FRIENDS, SUPER, REPORTED, LIST, SENT,
        SELF_UNLISTED, LAST_UPDATED;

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

    private fun convertSearchQuery(params: SearchLevelData): AdvancedSearchLevelData = AdvancedSearchLevelDataBuilder.builder {
        when (params.type) {
            SearchLevelType.USER_LEVELS -> {
                val userId = params.query.toIntOrNull()
                byUsers = if (userId != null) listOf(userId) else emptyList()
            }
            SearchLevelType.MAP_PACK, SearchLevelType.LIST -> {
                val levels = params.query.split(',')
                    // matching the behavior of php's int to string by trimming whitespace and then stopping at first invalid
                    .takeLast(100)
                    .mapNotNull { s -> s
                        .trimStart()
                        .takeWhile { it.isDigit() }
                        .toIntOrNull()
                    }
                idsIn = levels
            }
            else -> {
                startsWith = params.query
                val possibleId = params.query.toIntOrNull()
                if (possibleId != null) {
                    matchId = possibleId
                }
            }
        }

        if (params.epic || params.type == SearchLevelType.SUPER) {
            ratingMin = 2
        } else if (params.featured || params.type == SearchLevelType.FEATURED) {
            ratingMin = 1
        }

        if (params.original) {
            originalId = 0
        }

        if (params.type == SearchLevelType.TRENDING) {
            createdMin = Clock.System.now().minus(7.days)
        }

        if (params.type == SearchLevelType.MAGIC) {
            objectCountMin = 9999
            starsMax = 0
        }

        if (params.type == SearchLevelType.REPORTED) {
            reported = true
        }

        if (params.type == SearchLevelType.SENT) {
            sent = true
        }

        if (params.noCreatorPoints) {
            noCreatorPoints = true
        }

        if (params.noReupload) {
            reuploaded = false
        }

        unlistedBypassUser = params.currentUser
        if (params.type == SearchLevelType.SELF_UNLISTED) {
            unlisted = true
        }

        if (params.type == SearchLevelType.FOLLOWED) {
            byAccounts = params.followed
        }

        if (params.twoPlayer) {
            twoPlayer = true
        }

        if (params.noStar) {
            starsMax = 0
        }

        if (params.star || params.type == SearchLevelType.AWARDED) {
            starsMin = 1
        }

        if (params.uncompleted) {
            idsNotIn = params.completedLevels
        } else if (params.onlyCompleted) {
            idsIn = params.completedLevels
        }

        if (!params.len.isNullOrEmpty()) {
            lengths = params.len.map { LengthType.fromGJValue(it) }
        }

        if (!params.diff.isNullOrEmpty()) {
            difficulties = params.diff.map {
                when (it) {
                    // special diff filter
                    -1 -> DifficultyType.NA
                    -2 -> DifficultyType.DEMON
                    -3 -> DifficultyType.AUTO
                    else -> DifficultyType.fromGJValues(it, demon = false, auto = false)
                }
            }
        }

        if (params.audioTrack != null) {
            if (params.customSong) {
                songIdsIn = listOf(params.audioTrack)
            } else {
                audioTrack = params.audioTrack - 1
                customSong = false
            }
        } else if (params.customSong) {
            customSong = true
        }

        gameVersionMax = min(params.gameVersion, 19)

        sort = when (params.type) {
            SearchLevelType.FEATURED, SearchLevelType.SUPER, SearchLevelType.AWARDED ->
                AdvancedLevelSort.RATED
            SearchLevelType.MAP_PACK, SearchLevelType.LIST ->
                AdvancedLevelSort.BY_LIST
            SearchLevelType.MOST_DOWNLOADED ->
                AdvancedLevelSort.DOWNLOADS
            SearchLevelType.MOST_LIKED, SearchLevelType.TRENDING, SearchLevelType.SEARCH_STRING ->
                AdvancedLevelSort.LIKES
            SearchLevelType.REPORTED ->
                AdvancedLevelSort.REPORTED
            SearchLevelType.LAST_UPDATED ->
                AdvancedLevelSort.UPDATED
            SearchLevelType.SENT ->
                AdvancedLevelSort.SENT
            SearchLevelType.RECENT, SearchLevelType.USER_LEVELS, SearchLevelType.MAGIC, SearchLevelType.FOLLOWED, SearchLevelType.FRIENDS, SearchLevelType.SELF_UNLISTED ->
                AdvancedLevelSort.UPLOADED
        }

        total = params.count
        page = params.page
    }

    private fun mapApiLevelDataRecord(record: Record, levelData: String? = null, showRecord: Boolean = false): ApiLevelData {
        val songTitle = if (record.field(Songs.SONGS.TITLE) != null)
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
                download = record.get(Songs.SONGS.DOWNLOAD)!!,
                ingameSongSource = record.get(Songs.SONGS.INGAME_SONG_SOURCE)!!,
            ) else null

        return ApiLevelData(
            uuid = record.get(LevelData.LEVEL_DATA.DATA_ID)!!.toKotlinUuid(),
            name = record.get(LevelData.LEVEL_DATA.NAME)!!,
            description = record.get(LevelData.LEVEL_DATA.DESCRIPTION)!!,
            levelString = levelData,
            version = record.get(LevelData.LEVEL_DATA.VERSION)!!,
            audioTrack = record.get(LevelData.LEVEL_DATA.AUDIO_TRACK)!!,
            gameVersion = record.get(LevelData.LEVEL_DATA.GAME_VERSION)!!,
            length = record.get(LevelData.LEVEL_DATA.LENGTH)!!,
            replay = if (showRecord && record.field(LevelData.LEVEL_DATA.REPLAY) != null)
                record.get(LevelData.LEVEL_DATA.REPLAY) else null,
            password = record.get(LevelData.LEVEL_DATA.PASSWORD) ?: 0,
            createdAt = record.get(LevelData.LEVEL_DATA.CREATED_AT)?.toInstant()?.toKotlinInstant(),
            originalId = record.get(LevelData.LEVEL_DATA.ORIGINAL)!!,
            twoPlayer = record.get(LevelData.LEVEL_DATA.TWO_PLAYER)!!,
            songId = record.get(LevelData.LEVEL_DATA.SONG_ID) ?: 0,
            song = songInfo,
            capacityString = if (record.field(LevelData.LEVEL_DATA.CAPACITY_STRING) != null)
                record.get(LevelData.LEVEL_DATA.CAPACITY_STRING) else null,
            abandonedSince = if (record.field(LevelData.LEVEL_DATA.ABANDONED_SINCE) != null)
                record.get(LevelData.LEVEL_DATA.ABANDONED_SINCE)?.toInstant()?.toKotlinInstant() else null,
            objects = record.get(LevelData.LEVEL_DATA.OBJECT_COUNT)!!
        )

    }

    private fun mapApiLevelRecord(record: Record, levelData: String? = null, withRecord: Boolean = false): ApiLevel {
        val revision = mapApiLevelDataRecord(record, levelData, withRecord)

        return ApiLevel(
            id = record.get(Levels.LEVELS.LEVEL_ID)!!,
            author = ApiLevelUser(
                id = record.get(Levels.LEVELS.AUTHOR_ID)!!,
                name = record.get(Users.USERS.NAME)!!,
                account = if (record.field(Accounts.ACCOUNTS.ACCOUNT_ID) != null)
                    record.get(Accounts.ACCOUNTS.ACCOUNT_ID)
                else null,
            ),
            difficulty = record.get(Levels.LEVELS.DIFFICULTY)!!,
            downloads = record.get(Levels.LEVELS.DOWNLOADS)!!,
            likes = record.get(Levels.LEVELS.LIKES)!!,
            demon = record.get(Levels.LEVELS.DIFFICULTY_DEMON)!!,
            stars = record.get(Levels.LEVELS.STARS)!!,
            rating = record.get(Levels.LEVELS.RATING)!!,
            auto = record.get(Levels.LEVELS.DIFFICULTY_AUTO)!!,
            uploadDate = record.get(Levels.LEVELS.UPLOAD_DATE)?.toInstant()?.toKotlinInstant(),
            revisions = listOf(revision),
            reuploaded = record.get(Levels.LEVELS.REUPLOAD)!!,
        )
    }

    context(_: ApplicationData)
    suspend fun searchLevels(params: SearchLevelData): Paginated<ApiLevel> =
        searchLevelsAdvanced(convertSearchQuery(params))

    context(application: ApplicationData)
    suspend fun getLevelRevision(revisionId: Uuid): ApiLevelData? {
        val record = application.dsl.select(LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
            LevelData.LEVEL_DATA.VERSION, LevelData.LEVEL_DATA.AUDIO_TRACK, LevelData.LEVEL_DATA.GAME_VERSION,
            LevelData.LEVEL_DATA.PASSWORD, LevelData.LEVEL_DATA.CREATED_AT,
            LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER, LevelData.LEVEL_DATA.SONG_ID,
            LevelData.LEVEL_DATA.OBJECT_COUNT,  LevelData.LEVEL_DATA.LENGTH,
            LevelData.LEVEL_DATA.DATA_ID, LevelData.LEVEL_DATA.ABANDONED_SINCE, LevelData.LEVEL_DATA.CAPACITY_STRING
        )
            .from(LevelData.LEVEL_DATA)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(revisionId.toJavaUuid()))
            .awaitFirstOrNull() ?: return null

        return mapApiLevelDataRecord(record, null, true)
    }

    context(application: ApplicationData)
    fun getLevelRevisions(levelId: Int): List<ApiLevelData> {
        return application.dsl.select(LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
            LevelData.LEVEL_DATA.VERSION, LevelData.LEVEL_DATA.AUDIO_TRACK, LevelData.LEVEL_DATA.GAME_VERSION,
            LevelData.LEVEL_DATA.PASSWORD, LevelData.LEVEL_DATA.CREATED_AT,
            LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER, LevelData.LEVEL_DATA.SONG_ID,
            LevelData.LEVEL_DATA.OBJECT_COUNT,  LevelData.LEVEL_DATA.LENGTH,
            LevelData.LEVEL_DATA.DATA_ID, LevelData.LEVEL_DATA.ABANDONED_SINCE, LevelData.LEVEL_DATA.CAPACITY_STRING
        )
            .from(LevelData.LEVEL_DATA)
            .where(LevelData.LEVEL_DATA.LEVEL_ID.eq(levelId))
            .orderBy(LevelData.LEVEL_DATA.CREATED_AT.desc())
            .map { data ->
                mapApiLevelDataRecord(data, null, true)
            }
    }

    context(application: ApplicationData)
    private suspend fun getLevelData(filename: String): String {
        val levelPath = application.levelsDirectory.resolve(filename).normalize()
        if (!levelPath.startsWith(application.levelsDirectory)) {
            throw IllegalStateException("getLevelData: attempted to traverse outside of levelsDirectory with filename=$filename")
        }

        if (!levelPath.isRegularFile()) {
            return ""
        }

        return withContext(Dispatchers.IO) {
            levelPath.readText()
        }
    }

    context(application: ApplicationData)
    suspend fun clearLevelData(filename: String) {
        val levelPath = application.levelsDirectory.resolve(filename).normalize()

        if (!levelPath.startsWith(application.levelsDirectory)) {
            throw IllegalStateException("clearLevelData: attempted to traverse outside of levelsDirectory with filename=$filename")
        }

        withContext(Dispatchers.IO) {
            levelPath.deleteIfExists()
        }
    }

    context(application: ApplicationData)
    suspend fun downloadLevel(id: Int, withData: Boolean, withRecord: Boolean): ApiLevel? {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, Levels.LEVELS.DIFFICULTY, LevelData.LEVEL_DATA.DATA_FILENAME,
            Levels.LEVELS.RATING, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DESCRIPTION,
            LevelData.LEVEL_DATA.VERSION, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DOWNLOADS,
            LevelData.LEVEL_DATA.AUDIO_TRACK, LevelData.LEVEL_DATA.GAME_VERSION, Levels.LEVELS.LIKES,
            Levels.LEVELS.DIFFICULTY_DEMON, Levels.LEVELS.STARS, Levels.LEVELS.DIFFICULTY_AUTO, Levels.LEVELS.REUPLOAD,
            LevelData.LEVEL_DATA.REPLAY, LevelData.LEVEL_DATA.PASSWORD, Levels.LEVELS.UPLOAD_DATE,
            LevelData.LEVEL_DATA.CREATED_AT, LevelData.LEVEL_DATA.ORIGINAL, LevelData.LEVEL_DATA.TWO_PLAYER,
            LevelData.LEVEL_DATA.SONG_ID, LevelData.LEVEL_DATA.CAPACITY_STRING, LevelData.LEVEL_DATA.OBJECT_COUNT,
            LevelData.LEVEL_DATA.LENGTH, LevelData.LEVEL_DATA.DATA_ID, Users.USERS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID
        )
            .from(
                Levels.LEVELS.join(LevelData.LEVEL_DATA)
                .on(
                    LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                    .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
                    .join(Users.USERS)
                    .on(Users.USERS.USER_ID.eq(Levels.LEVELS.AUTHOR_ID))
                    .leftJoin(Accounts.ACCOUNTS)
                    .on(Accounts.ACCOUNTS.USER_ID.eq(Levels.LEVELS.AUTHOR_ID))
            )
            .where(
                Levels.LEVELS.LEVEL_ID.eq(id)
                .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .awaitFirstOrNull() ?: return null

        val levelData = if (withData)
                getLevelData(levelRecord.getValue(LevelData.LEVEL_DATA.DATA_FILENAME)!!)
            else null
        return mapApiLevelRecord(levelRecord, levelData, withRecord)
    }

    context(application: ApplicationData)
    fun getAllMapPacks(): Paginated<ApiMapPack> {
        val packRecords = application.dsl.selectFrom(MapPacks.MAP_PACKS)
            .orderBy(MapPacks.MAP_PACKS.STARS.asc(), MapPacks.MAP_PACKS.PACK_ID.asc())
            .map {
                ApiMapPack(
                    id = it.packId!!,
                    name = it.name,
                    levels = it.levels
                        .split(",").mapNotNull { levels -> levels.trim().toIntOrNull() },
                    stars = it.stars,
                    coins = it.coins,
                    difficulty = it.difficulty,
                    textColor = it.textColor,
                    barColor = it.barColor,
                )
            }

        return Paginated(
            items = packRecords,
            count = packRecords.size
        )
    }

    context(application: ApplicationData)
    suspend fun getMapPacks(page: Int): Paginated<ApiMapPack> {
        val packRecords = application.dsl.selectFrom(MapPacks.MAP_PACKS)
                .orderBy(MapPacks.MAP_PACKS.STARS.asc(), MapPacks.MAP_PACKS.PACK_ID.asc())
                .offset(page * 10)
                .limit(10)
                .map {
                    ApiMapPack(
                        id = it.packId!!,
                        name = it.name,
                        levels = it.levels
                            .split(",").mapNotNull { levels -> levels.trim().toIntOrNull() },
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

        return Paginated(packRecords, packCount)
    }

    context(application: ApplicationData)
    suspend fun createMapPack(name: String, levels: List<Int>, stars: Int, coins: Int, difficulty: Int, textColor: Int, barColor: Int): Int {
        return application.dsl.insertInto(MapPacks.MAP_PACKS,
            MapPacks.MAP_PACKS.NAME, MapPacks.MAP_PACKS.LEVELS, MapPacks.MAP_PACKS.STARS,
            MapPacks.MAP_PACKS.COINS, MapPacks.MAP_PACKS.DIFFICULTY, MapPacks.MAP_PACKS.TEXT_COLOR,
            MapPacks.MAP_PACKS.BAR_COLOR
        ).values(name, levels.joinToString(","), stars, coins, difficulty, textColor, barColor)
            .returningResult(MapPacks.MAP_PACKS.PACK_ID)
            .awaitSingle().value1()!!
    }

    context(application: ApplicationData)
    suspend fun getMapPack(packId: Int): ApiMapPack {
        val data = application.dsl.selectFrom(MapPacks.MAP_PACKS)
            .where(MapPacks.MAP_PACKS.PACK_ID.eq(packId))
            .awaitSingle()

        return ApiMapPack(
            id = data.packId!!,
            name = data.name,
            levels = data.levels
                .split(",").mapNotNull { it.trim().toIntOrNull() },
            stars = data.stars,
            coins = data.coins,
            difficulty = data.difficulty,
            textColor = data.textColor,
            barColor = data.barColor,
        )
    }

    context(application: ApplicationData)
    suspend fun editMapPack(id: Int, new: ActionsManager.MapPackEditData): ActionsManager.MapPackEditData {
        val original = getMapPack(id)

        application.dsl.update(MapPacks.MAP_PACKS)
            .set(MapPacks.MAP_PACKS.NAME, new.name ?: original.name)
            .set(MapPacks.MAP_PACKS.LEVELS, (new.levels ?: original.levels).joinToString(","))
            .set(MapPacks.MAP_PACKS.STARS, new.stars ?: original.stars)
            .set(MapPacks.MAP_PACKS.COINS, new.coins ?: original.coins)
            .set(MapPacks.MAP_PACKS.DIFFICULTY, new.difficulty ?: original.difficulty)
            .set(MapPacks.MAP_PACKS.TEXT_COLOR, new.textColor ?: original.textColor)
            .set(MapPacks.MAP_PACKS.BAR_COLOR, new.barColor ?: original.barColor)
            .where(MapPacks.MAP_PACKS.PACK_ID.eq(id))
            .awaitSingle()

        return ActionsManager.MapPackEditData(
            name=original.name,
            levels=original.levels,
            stars=original.stars,
            coins=original.coins,
            difficulty=original.difficulty,
            textColor=original.textColor,
            barColor=original.barColor,
        )
    }

    context(application: ApplicationData)
    suspend fun checkLevelExists(levelId: Int): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Levels.LEVELS)
                    .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                    .and(Levels.LEVELS.SOFT_DELETED.isNull)
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun getLevelCreator(levelId: Int): Int {
        return application.dsl.select(Levels.LEVELS.AUTHOR_ID)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle().value1()!!
    }

    context(application: ApplicationData)
    suspend fun hasCreatedLevel(levelId: Int, userId: Int): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(Levels.LEVELS)
                    .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
                    .and(Levels.LEVELS.AUTHOR_ID.eq(userId))
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun canDeleteLevel(levelId: Int, userId: Int): Boolean {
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

    context(application: ApplicationData)
    suspend fun markLevelDeleted(levelId: Int) {
        application.analyticsRegistry?.counter("user.stats", "type", "level_delete")?.increment()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.SOFT_DELETED, DSL.currentOffsetDateTime())
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        LevelPointsManager.updateLevelPoints(levelId)
    }

    context(application: ApplicationData)
    suspend fun removeLevelDeletion(levelId: Int) {
        application.dsl.update(Levels.LEVELS)
            .setNull(Levels.LEVELS.SOFT_DELETED)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        LevelPointsManager.updateLevelPoints(levelId)
    }

    context(application: ApplicationData)
    suspend fun restoreRevision(revisionId: Uuid) {
        val uuid = revisionId.toJavaUuid()

        val levelId = application.dsl.select(LevelData.LEVEL_DATA.LEVEL_ID)
            .from(LevelData.LEVEL_DATA)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(uuid))
            .awaitSingle().value1() ?: return

        application.dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.ABANDONED_SINCE, DSL.currentOffsetDateTime())
            .where(
                LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull
                    .and(LevelData.LEVEL_DATA.LEVEL_ID.eq(levelId)))
            .awaitFirstOrNull()

        application.dsl.update(LevelData.LEVEL_DATA)
            .setNull(LevelData.LEVEL_DATA.ABANDONED_SINCE)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(uuid))
            .awaitFirstOrNull()
    }

    context(application: ApplicationData)
    suspend fun markLevelDeletedBulk(ids: List<Int>) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.SOFT_DELETED, DSL.currentOffsetDateTime())
            .where(Levels.LEVELS.LEVEL_ID.`in`(ids))
            .awaitSingle()

        // 99% of the time we are not bulk deleting a rated level, or even deleting a rated level in the first place
        // level points update is still an individual job (for now) so this avoids the slow recalculation
        val changedPoints = application.dsl.select(Levels.LEVELS.LEVEL_ID)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.`in`(ids))
            .and(Levels.LEVELS.GIVEN_POINTS.greaterThan(0))
            .mapNotNull { it.value1() }

        for (levelId in changedPoints) {
            LevelPointsManager.updateLevelPoints(levelId)
        }
    }

    context(application: ApplicationData)
    suspend fun clearOldDeletedLevels() {
        // delete old versions (abandoned at least 30 days ago)
        val oldData = application.dsl.select(Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.DATA_ID, LevelData.LEVEL_DATA.DATA_FILENAME)
            .from(Levels.LEVELS)
            .innerJoin(LevelData.LEVEL_DATA)
            .on(LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID))
            .where(Levels.LEVELS.SOFT_DELETED.le(DSL.currentOffsetDateTime().sub(30)))
            .or(LevelData.LEVEL_DATA.ABANDONED_SINCE.le(DSL.currentOffsetDateTime().sub(30)))

        for (level in oldData) {
            val filename = level.value3()!!
            clearLevelData(filename)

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
    }

    data class LevelRating(
        val stars: Int,
        val rating: Int,
        val difficulty: Int,
        val auto: Boolean,
        val demon: Boolean,
        val reupload: Boolean,
    )

    context(application: ApplicationData)
    suspend fun getOriginalLevelRating(levelId: Int): LevelRating {
        val record = application.dsl.select(
            Levels.LEVELS.STARS, Levels.LEVELS.RATING, Levels.LEVELS.DIFFICULTY,
            Levels.LEVELS.DIFFICULTY_AUTO, Levels.LEVELS.DIFFICULTY_DEMON, Levels.LEVELS.REUPLOAD
        )
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        return LevelRating(
            record.value1()!!,
            record.value2()!!,
            record.value3()!!,
            record.value4()!!,
            record.value5()!!,
            record.value6()!!,
        )
    }

    context(application: ApplicationData)
    suspend fun updateLevelRating(levelId: Int, rating: Int) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.RATING, rating)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
        LevelPointsManager.updateLevelPoints(levelId)
    }

    context(application: ApplicationData)
    suspend fun refreshRateDate(levelId: Int) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.RATE_DATE, DSL.currentOffsetDateTime())
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun rateLevel(levelId: Int, stars: Int, difficulty: Int, demon: Boolean, auto: Boolean, rating: Int) {
        application.analyticsRegistry?.counter("user.stats", "type", "level_rate")?.increment()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.STARS, stars)
            .set(Levels.LEVELS.DIFFICULTY, difficulty)
            .set(Levels.LEVELS.DIFFICULTY_DEMON, demon)
            .set(Levels.LEVELS.DIFFICULTY_AUTO, auto)
            .set(Levels.LEVELS.RATING, rating)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        LevelPointsManager.updateLevelPoints(levelId)
    }

    context(application: ApplicationData)
    suspend fun renameLevel(levelId: Int, newName: String): String {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.NAME, LevelData.LEVEL_DATA.DATA_ID,
        )
            .from(
                Levels.LEVELS.join(LevelData.LEVEL_DATA)
                    .on(
                        LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                            .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
            )
            .where(
                Levels.LEVELS.LEVEL_ID.eq(levelId)
                    .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .awaitFirst()

        val oldName = levelRecord.value2()!!

        application.dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.NAME, newName)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(levelRecord.value3()))
            .awaitSingle()

        return oldName
    }

    context(application: ApplicationData)
    suspend fun changeLevelPassword(levelId: Int, newPassword: Int): Int {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.PASSWORD, LevelData.LEVEL_DATA.DATA_ID,
        )
            .from(
                Levels.LEVELS.join(LevelData.LEVEL_DATA)
                    .on(
                        LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                            .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
            )
            .where(
                Levels.LEVELS.LEVEL_ID.eq(levelId)
                    .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .awaitFirst()

        val oldPassword = levelRecord.value2()!!

        application.dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.PASSWORD, newPassword)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(levelRecord.value3()))
            .awaitSingle()

        return oldPassword
    }

    context(application: ApplicationData)
    suspend fun changeLevelSongId(levelId: Int, newSong: Int): Int {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.SONG_ID, LevelData.LEVEL_DATA.DATA_ID,
        )
            .from(
                Levels.LEVELS.join(LevelData.LEVEL_DATA)
                    .on(
                        LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                            .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
            )
            .where(
                Levels.LEVELS.LEVEL_ID.eq(levelId)
                    .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .awaitFirst()

        val oldSong = levelRecord.value2()!!

        application.dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.SONG_ID, newSong)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(levelRecord.value3()))
            .awaitSingle()

        return oldSong
    }

    context(application: ApplicationData)
    suspend fun changeLevelDescription(levelId: Int, newDescription: String): String {
        val levelRecord = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, LevelData.LEVEL_DATA.DESCRIPTION, LevelData.LEVEL_DATA.DATA_ID,
        )
            .from(
                Levels.LEVELS.join(LevelData.LEVEL_DATA)
                    .on(
                        LevelData.LEVEL_DATA.LEVEL_ID.eq(Levels.LEVELS.LEVEL_ID)
                            .and(LevelData.LEVEL_DATA.ABANDONED_SINCE.isNull))
            )
            .where(
                Levels.LEVELS.LEVEL_ID.eq(levelId)
                    .and(Levels.LEVELS.SOFT_DELETED.isNull))
            .awaitFirst()

        val oldDescription = levelRecord.value2()!!

        application.dsl.update(LevelData.LEVEL_DATA)
            .set(LevelData.LEVEL_DATA.DESCRIPTION, newDescription)
            .where(LevelData.LEVEL_DATA.DATA_ID.eq(levelRecord.value3()))
            .awaitSingle()

        return oldDescription
    }

    context(application: ApplicationData)
    suspend fun updateLevelPublicity(levelId: Int, unlisted: Boolean) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.UNLISTED, unlisted)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun updateLevelReupload(levelId: Int, reupload: Boolean) {
        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.REUPLOAD, reupload)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    data class MaxStatsData(
        val stars: Int,
        val demons: Int,
        val secretCoins: Int
    )

    context(application: ApplicationData)
    suspend fun getMaxStats(): MaxStatsData{
        val levelsData = application.dsl.select(
            DSL.coalesce(DSL.sum(Levels.LEVELS.STARS), BigDecimal.ZERO),
            DSL.count().filterWhere(Levels.LEVELS.DIFFICULTY_DEMON.eq(inline(true))),
        ).from(Levels.LEVELS)
            .where(Levels.LEVELS.STARS.greaterThan(0))
            .awaitSingle()

        val packsData = application.dsl.select(
            DSL.coalesce(DSL.sum(MapPacks.MAP_PACKS.STARS), BigDecimal.ZERO),
            DSL.coalesce(DSL.sum(MapPacks.MAP_PACKS.COINS), BigDecimal.ZERO)
        ).from(MapPacks.MAP_PACKS).awaitSingle()

        val starsTotal = ((levelsData.value1() + packsData.value1())
            .setScale(0, RoundingMode.CEILING)).toInt()

        val coinsTotal = packsData.value2().setScale(0, RoundingMode.CEILING).toInt()

        return MaxStatsData(
            stars = starsTotal + MAIN_LEVEL_STARS,
            demons = levelsData.value2() + MAIN_LEVEL_DEMONS,
            secretCoins = coinsTotal + MAIN_LEVEL_COINS,
        )
    }

    context(application: ApplicationData)
    fun getAllRatedLevels(): List<Pair<Int, Int>> {
        return application.dsl.select(Levels.LEVELS.LEVEL_ID, Levels.LEVELS.STARS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.STARS.greaterThan(0))
            .map {
                Pair(it.value1()!!, it.value2()!!)
            }
    }

    @OptIn(ExperimentalSerializationApi::class)
    context(application: ApplicationData)
    suspend fun reuploadLevel(baseUrl: Url, levelId: Int, userIp: InetAddress): Int? {
        val response = try {
            application.webClient.submitForm(
                formParameters = parameters {
                    append("gameVersion", "22")
                    append("binaryVersion", "47")
                    append("dvs", "3")
                    append("levelID", levelId.toString())
                    append("inc", "0")
                    append("secret", "Wmfd2893gb7")
                }
            ) {
                url(baseUrl)
                userAgent("")
            }
        } catch (_: UnresolvedAddressException) {
            return null
        } catch (_: ConnectTimeoutException) {
            return null
        }

        if (response.status != HttpStatusCode.OK) return null

        val body: String = response.body()
        if (body.isEmpty() || body.startsWith('-')) return null

        val levelData = body.split("#").firstOrNull() ?: return null

        val gjLevel = decodeFromGJFormat<GJLevel>(levelData)

        if (gjLevel.gameVersion > 19) {
            return -1
        }

        val description = Base64.UrlSafe.decode(gjLevel.description.toByteArray())
            .decodeToString()

        if (gjLevel.levelData.isNullOrEmpty()) {
            return -2
        }

        val hash = MessageDigest.getInstance("SHA-256")
            .digest(gjLevel.levelData.toByteArray())
            .toHexString()

        val levelPath = storeLevelData(gjLevel.levelData)

        val system = UsersManager.getSystemUser()

        return uploadLevel(
            info = UploadLevelData(
                name = WordFilter.filterAndCheck(gjLevel.name) ?: return -2,
                description = WordFilter.filter(description),
                version = gjLevel.version,
                length = gjLevel.length,
                audioTrack = gjLevel.audioTrack,
                gameVersion = gjLevel.gameVersion,
                auto = gjLevel.auto,
                password = 1,
                original = levelId,
                twoPlayer = gjLevel.twoPlayer,
                songId = gjLevel.songId,
                objectCount = gjLevel.objects,
                replayString = gjLevel.replay ?: "",
                capacityString = gjLevel.capacityString,
                uploadIp = userIp
            ),
            accountId = system.accountId,
            authorId = system.userId,
            dataFilename = levelPath,
            levelHash = hash,
            reupload = true,
        )
    }

    context(application: ApplicationData)
    suspend fun dispatchCommand(name: String, args: List<String>, userInfo: CommandUserInfo): Boolean {
        val command = registeredCommands[name] ?: return false

        if (userInfo.permissions < command.requiredPermissions) {
            if (!command.allowCreator || !this.hasCreatedLevel(userInfo.levelId, userInfo.userId)) {
                return false
            }
        }

        return command.onCommand(userInfo, args)
    }

    fun registerCommand(command: BaseCommand) {
        if (registeredCommands.contains(command.name)) {
            throw IllegalStateException("attempted to register command that already exists")
        }

        registeredCommands[command.name] = command
    }
}