package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.AccountStats
import dev.xyze.lychee.api.models.ApiAction
import dev.xyze.lychee.api.models.ApiActionTopRow
import dev.xyze.lychee.api.models.ApiStats
import dev.xyze.lychee.api.models.CommentStats
import dev.xyze.lychee.api.models.LeaderboardStats
import dev.xyze.lychee.api.models.LevelRow
import dev.xyze.lychee.api.models.LevelStats
import dev.xyze.lychee.api.models.Paginated
import dev.xyze.lychee.api.models.ShortStatTypes
import dev.xyze.lychee.utils.webhook.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.impl.DSL.*
import org.jooq.lychee.enums.ActionTypes
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Actions
import org.jooq.lychee.tables.Bans
import org.jooq.lychee.tables.CommentActions
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.LevelActions
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.math.BigDecimal
import java.net.InetAddress
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.time.toKotlinInstant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.toKotlinUuid

object ActionsManager {
    private val client = HttpClient(CIO)
    data class ActionsUserIdentifier(
        val accountId: Int? = null,
        val userId: Int? = null,
        val ip: InetAddress? = null,
    )

    context(application: ApplicationData)
    private suspend fun insertActionGeneric(user: ActionsUserIdentifier, type: ActionTypes, id: Int, value1: JsonElement? = null, value2: JsonElement? = null) {
        val inet = if (user.ip != null) Inet.inet(user.ip) else null
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID,
            Actions.ACTIONS.VALUE1, Actions.ACTIONS.VALUE2
        ).values(
            user.accountId, user.userId, inet,
            type, id,
            if (value1 != null)
                JSONB.valueOf(value1.toString())
            else null,
            if (value2 != null)
                    JSONB.valueOf(value2.toString())
            else null
        ).awaitSingle()
    }

    context(_: ApplicationData)
    suspend fun insertLevelUpdate(user: ActionsUserIdentifier, levelId: Int, oldId: UUID, newId: UUID?) {
        val actionsDataPre = buildJsonObject {
            put("data_id", oldId.toString())
        }

        val actionsDataPost = buildJsonObject {
            put("data_id", newId?.toString())
        }

        this.insertActionGeneric(user, ActionTypes.LEVEL_UPDATE, levelId, actionsDataPre, actionsDataPost)
    }

    context(_: ApplicationData)
    suspend fun insertLevelUpload(user: ActionsUserIdentifier, levelId: Int, dataId: UUID) {
        val actionsData = buildJsonObject {
            put("data_id", dataId.toString())
        }

        this.insertActionGeneric(user, ActionTypes.LEVEL_UPLOAD, levelId, actionsData)
    }

    context(_: ApplicationData)
    suspend fun insertCommentDelete(user: ActionsUserIdentifier, commentId: Long) {
        this.insertActionGeneric(user,ActionTypes.COMMENT_DELETE, commentId.toInt())
    }

    context(_: ApplicationData)
    suspend fun insertLevelDelete(user: ActionsUserIdentifier, levelId: Int, reason: String? = null) {
        val actionsData = buildJsonObject {
            put("reason", reason)
        }

        this.insertActionGeneric(user, ActionTypes.LEVEL_DELETE, levelId, actionsData)
    }

    @Serializable
    data class LevelRateData(
        val stars: Int? = null,
        val difficulty: String? = null,
        val rating: Int? = null,
        @SerialName("disable_host_points")
        val disableHostPoints: Boolean? = null,
    )

    context(_: ApplicationData)
    suspend fun insertLevelRate(user: ActionsUserIdentifier, levelId: Int, data: LevelRateData) {
        val actionsData = Json.encodeToJsonElement(data)

        this.insertActionGeneric(user, ActionTypes.LEVEL_RATE, levelId, actionsData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelSharePoints(user: ActionsUserIdentifier, levelId: Int, targetUser: Int) {
        val actionsData = buildJsonObject {
            put("target", targetUser)
        }

        this.insertActionGeneric(user, ActionTypes.SHARE_POINTS, levelId, actionsData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelClearSharePoints(user: ActionsUserIdentifier, levelId: Int) {
        this.insertActionGeneric(user, ActionTypes.CLEAR_SHARED_POINTS, levelId)
    }

    @Serializable
    data class LevelEditData(
        val author: Int? = null,
        val name: String? = null,
        val password: Int? = null,
        @SerialName("song_id")
        val songId: Int? = null,
        val description: String? = null,
        val reupload: Boolean? = null,
    )

    context(_: ApplicationData)
    suspend fun insertLevelEdit(user: ActionsUserIdentifier, levelId: Int, dataPre: LevelEditData, dataPost: LevelEditData) {
        this.insertActionGeneric(
            user,
            ActionTypes.LEVEL_EDIT,
            levelId,
            Json.encodeToJsonElement(dataPre),
            Json.encodeToJsonElement(dataPost)
        )
    }

    context(_: ApplicationData)
    suspend fun insertLevelChangeAccount(user: ActionsUserIdentifier, levelId: Int, targetUser: Int, originalUser: Int) {
        val actionsPreData = LevelEditData(author = originalUser)
        val actionsPostData = LevelEditData(author = targetUser)

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelRename(user: ActionsUserIdentifier, levelId: Int, originalName: String, newName: String) {
        val actionsPreData = LevelEditData(name = originalName)
        val actionsPostData = LevelEditData(name = newName)

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelPasswordChange(user: ActionsUserIdentifier, levelId: Int, originalPass: Int, newPass: Int) {
        val actionsPreData = LevelEditData(password = originalPass)
        val actionsPostData = LevelEditData(password = newPass)

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelSongChange(user: ActionsUserIdentifier, levelId: Int, originalSong: Int, newSong: Int) {
        val actionsPreData = LevelEditData(songId = originalSong)
        val actionsPostData = LevelEditData(songId = newSong)

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelDescriptionChange(user: ActionsUserIdentifier, levelId: Int, original: String, new: String) {
        val actionsPreData = LevelEditData(description = original)
        val actionsPostData = LevelEditData(description = new)

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelReuploadChange(user: ActionsUserIdentifier, levelId: Int, originalReupload: Boolean, newReupload: Boolean) {
        val actionsPreData = LevelEditData(reupload = originalReupload)
        val actionsPostData = LevelEditData(reupload = newReupload)

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData)
    }

    context(_: ApplicationData)
    suspend fun insertLevelPublicityChange(user: ActionsUserIdentifier, levelId: Int, unlisted: Boolean) {
        val actionsPreData = buildJsonObject {
            put("unlisted", unlisted)
        }

        this.insertActionGeneric(user, ActionTypes.LEVEL_PUBLICITY, levelId, actionsPreData)
    }

    context(_: ApplicationData)
    suspend fun insertUserBan(user: ActionsUserIdentifier, userId: Int, type: String) {
        val actionsData = buildJsonObject {
            put("type", type)
        }

        this.insertActionGeneric(user, ActionTypes.CREATE_BAN, userId, actionsData)
    }

    context(_: ApplicationData)
    suspend fun insertUserBanRemoval(user: ActionsUserIdentifier, userId: Int, type: String) {
        val actionsData = buildJsonObject {
            put("type", type)
        }

        this.insertActionGeneric(user, ActionTypes.REMOVE_BAN, userId, actionsData)
    }

    @Serializable
    data class SongEditData(
        val name: String? = null,
        val author: String? = null,
        val download: String? = null,
    )

    context(_: ApplicationData)
    suspend fun insertSongEdit(user: ActionsUserIdentifier, songId: Int, dataPre: SongEditData, dataPost: SongEditData) {
        this.insertActionGeneric(
            user,
            ActionTypes.SONG_EDIT,
            songId,
            Json.encodeToJsonElement(dataPre),
            Json.encodeToJsonElement(dataPost)
        )
    }

    context(_: ApplicationData)
    suspend fun insertPackCreate(user: ActionsUserIdentifier, packId: Int) {
        this.insertActionGeneric(user, ActionTypes.PACK_CREATE, packId)
    }

    @Serializable
    data class MapPackEditData(
        val name: String? = null,
        val levels: List<Int>? = null,
        val stars: Int? = null,
        val coins: Int? = null,
        val difficulty: Int? = null,
        @SerialName("text_color")
        val textColor: Int? = null,
        @SerialName("bar_color")
        val barColor: Int? = null,
    )

    context(_: ApplicationData)
    suspend fun insertPackEdit(user: ActionsUserIdentifier, packId: Int, dataPre: MapPackEditData, dataPost: MapPackEditData) {
        this.insertActionGeneric(
            user,
            ActionTypes.PACK_EDIT,
            packId,
            Json.encodeToJsonElement(dataPre),
            Json.encodeToJsonElement(dataPost)
        )
    }

    context(_: ApplicationData)
    suspend fun insertBulkCommentManage(user: ActionsUserIdentifier, ids: List<Long>, type: String) {
        val jsonData = buildJsonObject {
            put("ids", Json.encodeToJsonElement(ids))
            put("type", type)
        }

        this.insertActionGeneric(user, ActionTypes.COMMENT_BULK_MANAGE, -1, jsonData)
    }

    @Serializable
    data class AccountEditData(
        val username: String? = null,
        val password: Boolean = false,
        @SerialName("permission_level")
        val permissionLevel: Int? = null,
        val verified: Boolean? = null,
    )

    context(_: ApplicationData)
    suspend fun insertAccountEdit(user: ActionsUserIdentifier, targetAccountId: Int, data: AccountEditData) {
        this.insertActionGeneric(user, ActionTypes.ACCOUNT_EDIT, targetAccountId, Json.encodeToJsonElement(data))
    }

    context(_: ApplicationData)
    suspend fun insertSongReupload(user: ActionsUserIdentifier, songId: Int, url: String) {
        val data = buildJsonObject {
            put("url", url)
        }

        this.insertActionGeneric(user, ActionTypes.SONG_REUPLOAD, songId, data)
    }

    context(_: ApplicationData)
    suspend fun insertLevelReupload(user: ActionsUserIdentifier, uploadedLevel: Int, baseLevel: Int, hostname: String) {
        val data = buildJsonObject {
            put("level_id", baseLevel)
            put("host", hostname)
        }

        this.insertActionGeneric(user, ActionTypes.LEVEL_REUPLOAD, uploadedLevel, data)
    }

    context(_: ApplicationData)
    suspend fun insertAccountDelete(user: ActionsUserIdentifier, accountId: Int) {
        this.insertActionGeneric(user, ActionTypes.ACCOUNT_DELETE, accountId)
    }

    context(application: ApplicationData)
    suspend fun checkLevelReuploadLimit(user: ActionsUserIdentifier): Int {
        val inet = Inet.inet(user.ip)
        val targetTime = OffsetDateTime.now().minusHours(24)

        return application.dsl.selectCount()
            .from(Actions.ACTIONS)
            .where(Actions.ACTIONS.TYPE.eq(ActionTypes.LEVEL_REUPLOAD))
            .and(Actions.ACTIONS.BY_ACCOUNT.eq(user.accountId)
                    .or(Actions.ACTIONS.IP.eq(inet))
            )
            .and(Actions.ACTIONS.TIMESTAMP.greaterThan(targetTime))
            .awaitSingle()
            .value1()
    }

    context(application: ApplicationData)
    suspend fun checkLevelReuploaded(levelId: Int, host: String): Boolean {
        // gmdprivateserver behavior was to assume all levels came from boomlings
        return if (host == "www.boomlings.com") {
            application.dsl.select(exists(selectOne()
                .from(Actions.ACTIONS)
                .where(Actions.ACTIONS.TYPE.eq(ActionTypes.LEVEL_REUPLOAD))
                .and(jsonbGetAttribute(Actions.ACTIONS.VALUE1, "level_id").eq(JSONB.valueOf(levelId.toString())))
                .and(jsonbGetAttribute(Actions.ACTIONS.VALUE1, "host").isNull
                    .or(jsonbGetAttributeAsText(Actions.ACTIONS.VALUE1, "host").eq(host)))))
                .awaitSingle().value1()
        } else {
            application.dsl.select(exists(selectOne()
                .from(Actions.ACTIONS)
                .where(Actions.ACTIONS.TYPE.eq(ActionTypes.LEVEL_REUPLOAD))
                .and(jsonbGetAttribute(Actions.ACTIONS.VALUE1, "level_id").eq(JSONB.valueOf(levelId.toString())))
                .and(jsonbGetAttributeAsText(Actions.ACTIONS.VALUE1, "host").eq(host))))
                .awaitSingle().value1()
        }
    }

    data class ActionsSearchParams(
        val limit: Int,
        val page: Int,
        val types: List<ActionTypes>? = null,

        val onId: Int? = null,
        val byUser: Int? = null,
        val byAccount: Int? = null,
        val byIp: InetAddress? = null,

        val allowIp: Boolean? = false
    )

    context(application: ApplicationData)
    private fun buildSearchQuery(params: ActionsSearchParams, count: Boolean): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Actions.ACTIONS)

        if (!count) {
            query.addSelect(
                Actions.ACTIONS.ACTION_ID, Actions.ACTIONS.ON_ID,
                Actions.ACTIONS.TYPE, Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER,
                Actions.ACTIONS.VALUE1, Actions.ACTIONS.VALUE2, Actions.ACTIONS.TIMESTAMP
            )

            if (params.allowIp == true) {
                query.addSelect(Actions.ACTIONS.IP)
            }
        } else {
            query.addSelect(count())
        }

        if (!params.types.isNullOrEmpty()) {
            query.addConditions(Actions.ACTIONS.TYPE.`in`(params.types))
        }

        if (params.onId != null) {
            query.addConditions(Actions.ACTIONS.ON_ID.eq(params.onId))
        }

        var byFilter: Condition = falseCondition()
        if (params.byUser != null) {
            byFilter = byFilter.or(Actions.ACTIONS.BY_USER.eq(params.byUser))
        }

        if (params.byAccount != null) {
            byFilter = byFilter.or(Actions.ACTIONS.BY_ACCOUNT.eq(params.byAccount))
        }

        if (params.byIp != null) {
            val inet = Inet.inet(params.byIp)
            byFilter = byFilter.or(Actions.ACTIONS.IP.eq(inet))
        }

        if (params.byUser != null || params.byAccount != null || params.byIp != null) {
            query.addConditions(byFilter)
        }

        if (!count) {
            query.addLimit(params.limit)
            query.addOffset(params.limit * params.page)
            query.addOrderBy(Actions.ACTIONS.TIMESTAMP.desc())
        }

        return query
    }

    context(_: ApplicationData)
    suspend fun listActions(params: ActionsSearchParams): Paginated<ApiAction> {
        val totalCount = buildSearchQuery(params, true)
            .awaitSingle().get(0, Int::class.java)

        if (totalCount == 0) {
            return Paginated(emptyList(), 0)
        }

        val actions = buildSearchQuery(params, false).map { record ->
            val value1 = record.get(Actions.ACTIONS.VALUE1)?.let {
                Json.parseToJsonElement(it.toString())
            }

            val value2 = record.get(Actions.ACTIONS.VALUE2)?.let {
                Json.parseToJsonElement(it.toString())
            }

            ApiAction(
                id = record.get(Actions.ACTIONS.ACTION_ID)!!.toKotlinUuid(),
                ip = if (params.allowIp == true)
                    record.get(Actions.ACTIONS.IP)?.address()?.hostAddress
                else null,
                onId = record.get(Actions.ACTIONS.ON_ID),
                type = record.get(Actions.ACTIONS.TYPE)!!.literal,
                accountId = record.get(Actions.ACTIONS.BY_ACCOUNT),
                userId = record.get(Actions.ACTIONS.BY_USER),
                timestamp = record.get(Actions.ACTIONS.TIMESTAMP)!!.toInstant().toKotlinInstant(),
                value1 = value1,
                value2 = value2,
            )
        }

        return Paginated(actions, totalCount)
    }

    context(application: ApplicationData)
    fun getTopActions(): List<ApiActionTopRow> {
        val rateField = count().filterWhere(Actions.ACTIONS.TYPE.eq(ActionTypes.LEVEL_RATE))

        return application.dsl.select(
            Accounts.ACCOUNTS.ACCOUNT_ID, Accounts.ACCOUNTS.NAME, Accounts.ACCOUNTS.PERMISSION_LEVEL,
            rateField.`as`("RATE_FIELD"),
            count()
        )
            .from(Actions.ACTIONS)
            .join(Accounts.ACCOUNTS)
            .on(Actions.ACTIONS.BY_ACCOUNT.eq(Accounts.ACCOUNTS.ACCOUNT_ID))
            .groupBy(Accounts.ACCOUNTS.ACCOUNT_ID)
            .having(rateField.gt(0).or(Accounts.ACCOUNTS.PERMISSION_LEVEL.gt(0)))
            .orderBy(DSL.field("\"RATE_FIELD\"").desc())
            .map {
                ApiActionTopRow(
                    username = it.value2()!!,
                    id = it.value1()!!,
                    permissions = it.value3()!!,
                    allActions = it.value5(),
                    rateActions = it.value4()
                )
            }
    }

    context(application: ApplicationData)
    private suspend fun getLevelStats(): LevelStats {
        // this is dumb. we should cache it?
        val statsRecord = application.dsl.select(
            count(), // total_total
            count().filterWhere(Levels.LEVELS.STARS.eq(inline(0))), // total_unrated
            count().filterWhere(Levels.LEVELS.STARS.greaterThan(inline(0))), // total_rated
            count().filterWhere(Levels.LEVELS.RATING.ge(inline(1))), // total_featured
            count().filterWhere(Levels.LEVELS.RATING.ge(inline(2))), // total_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(0))), // na_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(0)).and(Levels.LEVELS.STARS.eq(inline(0)))), // na_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(0)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // na_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(0)).and(Levels.LEVELS.RATING.ge(inline(1)))), // na_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(0)).and(Levels.LEVELS.RATING.ge(inline(2)))), // na_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(1))), // easy_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(1)).and(Levels.LEVELS.STARS.eq(inline(0)))), // easy_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(1)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // easy_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(1)).and(Levels.LEVELS.RATING.ge(inline(1)))), // easy_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(1)).and(Levels.LEVELS.RATING.ge(inline(2)))), // easy_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(2))), // normal_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(2)).and(Levels.LEVELS.STARS.eq(inline(0)))), // normal_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(2)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // normal_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(2)).and(Levels.LEVELS.RATING.ge(inline(1)))), // normal_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(2)).and(Levels.LEVELS.RATING.ge(inline(2)))), // normal_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(3))), // hard_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(3)).and(Levels.LEVELS.STARS.eq(inline(0)))), // hard_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(3)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // hard_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(3)).and(Levels.LEVELS.RATING.ge(inline(1)))), // hard_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(3)).and(Levels.LEVELS.RATING.ge(inline(2)))), // hard_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(4))), // harder_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(4)).and(Levels.LEVELS.STARS.eq(inline(0)))), // harder_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(4)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // harder_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(4)).and(Levels.LEVELS.RATING.ge(inline(1)))), // harder_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(4)).and(Levels.LEVELS.RATING.ge(inline(2)))), // harder_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(5))), // insane_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(5)).and(Levels.LEVELS.STARS.eq(inline(0)))), // insane_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(5)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // insane_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(5)).and(Levels.LEVELS.RATING.ge(inline(1)))), // insane_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY.eq(inline(5)).and(Levels.LEVELS.RATING.ge(inline(2)))), // insane_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY_AUTO.eq(inline(true))), // auto_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY_AUTO.eq(inline(true)).and(Levels.LEVELS.STARS.eq(inline(0)))), // auto_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY_AUTO.eq(inline(true)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // auto_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY_AUTO.eq(inline(true)).and(Levels.LEVELS.RATING.ge(inline(1)))), // auto_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY_AUTO.eq(inline(true)).and(Levels.LEVELS.RATING.ge(inline(2)))), // auto_epic

            count().filterWhere(Levels.LEVELS.DIFFICULTY_DEMON.eq(inline(true))), // demon_total
            count().filterWhere(Levels.LEVELS.DIFFICULTY_DEMON.eq(inline(true)).and(Levels.LEVELS.STARS.eq(inline(0)))), // demon_unrated
            count().filterWhere(Levels.LEVELS.DIFFICULTY_DEMON.eq(inline(true)).and(Levels.LEVELS.STARS.greaterThan(inline(0)))), // demon_rated
            count().filterWhere(Levels.LEVELS.DIFFICULTY_DEMON.eq(inline(true)).and(Levels.LEVELS.RATING.ge(inline(1)))), // demon_featured
            count().filterWhere(Levels.LEVELS.DIFFICULTY_DEMON.eq(inline(true)).and(Levels.LEVELS.RATING.ge(inline(2)))), // demon_epic
        ).from(Levels.LEVELS).awaitSingle()

        val statsToRow = { record: Record, offset: Int ->
            LevelRow(
                total = record.get(offset + 0) as Int,
                unrated = record.get(offset + 1) as Int,
                rated = record.get(offset + 2) as Int,
                featured = record.get(offset + 3) as Int,
                epic = record.get(offset + 4) as Int
            )
        }

        return LevelStats(
            total = statsToRow(statsRecord, 0),
            na = statsToRow(statsRecord, 5),
            easy = statsToRow(statsRecord, 10),
            normal = statsToRow(statsRecord, 15),
            hard = statsToRow(statsRecord, 20),
            harder = statsToRow(statsRecord, 25),
            insane = statsToRow(statsRecord, 30),
            auto = statsToRow(statsRecord, 35),
            demon = statsToRow(statsRecord, 40)
        )
    }

    context(application: ApplicationData)
    private suspend fun getAccountsStats(): AccountStats {
        val userCount = application.dsl.select(
            count(),
            count()
                .filterWhere(Users.USERS.STATS_UPDATED
                    .greaterThan(currentOffsetDateTime().sub(inline(7)))),
            count()
                .filterWhere(Users.USERS.STATS_UPDATED
                    .greaterThan(currentOffsetDateTime().sub(inline(30))))
        )
            .from(Users.USERS)
            .awaitSingle()

        val accountCount = application.dsl.select(count())
            .from(Accounts.ACCOUNTS)
            .awaitSingle().value1()

        val actionsCount = application.dsl.select(count())
            .from(Actions.ACTIONS)
            .awaitSingle().value1()

        val levelActionsCount = application.dsl.select(count())
            .from(LevelActions.LEVEL_ACTIONS)
            .awaitSingle().value1()

        val commentActionsCount = application.dsl.select(count())
            .from(CommentActions.COMMENT_ACTIONS)
            .awaitSingle().value1()

        return AccountStats(
            users = userCount.value1(),
            registered = accountCount,
            totalActions = actionsCount + levelActionsCount + commentActionsCount,
            activeThisMonth = userCount.value3(),
            activeThisWeek = userCount.value2(),
        )
    }

    context(application: ApplicationData)
    private suspend fun getCommentsStats(): CommentStats {
        val commentsCounts = application.dsl.select(
            count(),
            count().filterWhere(Accounts.ACCOUNTS.PERMISSION_LEVEL.greaterThan(0))
        ).from(Comments.COMMENTS)
            .leftJoin(Accounts.ACCOUNTS)
            .on(Comments.COMMENTS.AUTHOR_ID.eq(Accounts.ACCOUNTS.USER_ID))
            .awaitSingle()

        return CommentStats(
            everyone = commentsCounts.value1(),
            moderators = commentsCounts.value2()
        )
    }

    context(application: ApplicationData)
    private suspend fun getLeaderboardsStats(): LeaderboardStats {
        val leaderboardSums = application.dsl.select(
            count().filterWhere(Bans.BANS.TYPE.isNull),
            count().filterWhere(Bans.BANS.TYPE.isNotNull),
            coalesce(sum(Users.USERS.STARS).filterWhere(Bans.BANS.TYPE.isNull), BigDecimal.ZERO),
            coalesce(sum(Users.USERS.COINS).filterWhere(Bans.BANS.TYPE.isNull), BigDecimal.ZERO),
            coalesce(sum(Users.USERS.DEMONS).filterWhere(Bans.BANS.TYPE.isNull), BigDecimal.ZERO),
        )
            .from(Users.USERS)
            .leftJoin(Bans.BANS)
            .on(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD)))
            .awaitSingle()

        val totalPoints = application.dsl.select(
            coalesce(sum(Users.USERS.POINTS), BigDecimal.ZERO),
        )
            .from(Users.USERS)
            .leftJoin(Bans.BANS)
            .on(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.CREATOR)))
            .where(Bans.BANS.TYPE.isNull)
            .awaitSingle().value1()


        return LeaderboardStats(
            unbanned = leaderboardSums.value1(),
            banned = leaderboardSums.value2(),
            starsCollected = leaderboardSums.value3().toInt(),
            coinsCollected = leaderboardSums.value4().toInt(),
            demonsCompleted = leaderboardSums.value5().toInt(),
            pointsRewarded = totalPoints.toInt()
        )
    }

    context(application: ApplicationData)
    suspend fun getPingNumber(): Int {
        return application.dsl.select(one())
            .awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun getStatsShort(toFetch: Collection<ShortStatTypes>): Map<ShortStatTypes, Int> {
        // for the purposes of time measurement, we always fetch stats
        val leaderboardStats = this.getLeaderboardsStats()

        val r = mutableMapOf<ShortStatTypes, Int>()

        for (stat in toFetch) {
            val insert = when (stat) {
                ShortStatTypes.TOTAL_LEVELS -> application.dsl.select(count())
                    .from(Levels.LEVELS)
                    .awaitSingle().value1()
                ShortStatTypes.TOTAL_SONGS -> application.dsl.select(count())
                    .from(Songs.SONGS)
                    .awaitSingle().value1()
                ShortStatTypes.TOTAL_COMMENTS -> application.dsl.select(count())
                    .from(Comments.COMMENTS)
                    .awaitSingle().value1()
                ShortStatTypes.TOTAL_ACCOUNTS -> application.dsl.select(count())
                    .from(Accounts.ACCOUNTS)
                    .awaitSingle().value1()
                ShortStatTypes.TOTAL_USERS -> leaderboardStats.unbanned
                ShortStatTypes.STARS_COLLECTED -> leaderboardStats.starsCollected
                ShortStatTypes.DEMONS_COLLECTED -> leaderboardStats.demonsCompleted
                ShortStatTypes.POINTS_COLLECTED -> leaderboardStats.pointsRewarded
            }

            r[stat] = insert
        }

        return r
    }

    context(_: ApplicationData)
    suspend fun getFullStats(): ApiStats {
        return ApiStats(
            level = this.getLevelStats(),
            account = this.getAccountsStats(),
            comment = this.getCommentsStats(),
            leaderboard = this.getLeaderboardsStats()
        )
    }

    enum class WebhookType {
        PUBLIC_ACTIONS,
        SENDS,
        MOD_ACTIONS
    }

    context(application: ApplicationData)
    suspend fun postGenericWebhook(
        type: WebhookType,
        title: String,
        details: String,
        actionBy: RateWebhookActionBy,
        accentColor: Int? = null
    ) {
        val url = when (type) {
            WebhookType.PUBLIC_ACTIONS -> application.webhookConfig.publicActionsUrl
            WebhookType.SENDS -> application.webhookConfig.sendsUrl
            WebhookType.MOD_ACTIONS -> application.webhookConfig.actionsUrl
        } ?: return

        val toolsUrl = application.generalConfig.toolsPageUrl
        val byLink = "[${escapeMarkdown(actionBy.name)}](${toolsUrl}/accounts/${actionBy.id})"

        val container = ContainerComponent(
            listOf(TextDisplayComponent(
                "## $title\n$details\n-# Performed by $byLink"
            )),
            accentColor = accentColor
        )

        val payload = Json.encodeToString(
            ComponentsMessage(
                components = listOf(container)
            )
        )

        val response = client.post(url) {
            url {
                parameters.append("with_components", "true")
            }

            contentType(ContentType.Application.Json)
            setBody(payload)
        }

        if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.NoContent) {
            val body = response.bodyAsText()
            throw IllegalStateException("failed to send webhook - status code ${response.status} with body $body")
        }
    }

    context(application: ApplicationData)
    suspend fun postRateWebhook(
        action: ActionType,
        level: RateWebhookLevel,
        song: RateWebhookSong,
        actionBy: RateWebhookActionBy,
        reason: String? = null,
    ) {
        val url = if (action == ActionType.SEND) application.webhookConfig.sendsUrl else application.webhookConfig.publicActionsUrl
        if (url == null) {
            return
        }

        val payload = Json.encodeToString(
            createRateWebhook(
                action,
                level,
                song,
                actionBy,
                reason,
                application.webhookConfig.emotes,
                application.generalConfig.toolsPageUrl,
            )
        )

        val response = client.post(url) {
            url {
                parameters.append("with_components", "true")
            }

            setBody(MultiPartFormDataContent(
                formData {
                    append("payload_json", payload, Headers.build {
                        append(HttpHeaders.ContentType, "application/json")
                    })

                    append("files[0]", buildStarImage(level.stars, level.difficulty, level.rating), Headers.build {
                        append(HttpHeaders.ContentType, "image/png")
                        append(HttpHeaders.ContentDisposition, "filename=\"diff.png\"")
                    })
                },
            ))
        }

        if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.NoContent) {
            val body = response.bodyAsText()
            throw IllegalStateException("failed to send webhook - status code ${response.status} with body $body")
        }
    }
}