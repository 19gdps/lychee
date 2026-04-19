package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.AccountStats
import dev.xyze.lychee.api.models.ApiStats
import dev.xyze.lychee.api.models.CommentStats
import dev.xyze.lychee.api.models.LeaderboardStats
import dev.xyze.lychee.api.models.LevelRow
import dev.xyze.lychee.api.models.LevelStats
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
import io.ktor.http.parameters
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Record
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
import org.jooq.lychee.tables.Tasks
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.math.BigDecimal
import java.net.InetAddress
import java.time.OffsetDateTime
import java.util.UUID

object ActionsManager {
    private val client = HttpClient(CIO)
    data class ActionsUserIdentifier(
        val accountId: Int?,
        val userId: Int?,
        val ip: InetAddress?,
    )

    suspend fun insertLevelUpdate(dsl: DSLContext, user: ActionsUserIdentifier, levelId: Int, oldId: UUID, newId: UUID?) {
        val actionsDataPre = buildJsonObject {
            put("data_id", oldId.toString())
        }.toString()

        val actionsDataPost = buildJsonObject {
            put("data_id", newId?.toString())
        }.toString()

        val inet = Inet.inet(user.ip)

        dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID,
            Actions.ACTIONS.VALUE1, Actions.ACTIONS.VALUE2
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.LEVEL_UPDATE, levelId,
            JSONB.valueOf(actionsDataPre), JSONB.valueOf(actionsDataPost)
        ).awaitSingle()
    }

    suspend fun insertCommentDelete(user: ActionsUserIdentifier, commentId: Long, application: ApplicationData) {
        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.COMMENT_DELETE, commentId.toInt(),
        ).awaitSingle()
    }

    suspend fun insertLevelDelete(user: ActionsUserIdentifier, levelId: Int, reason: String? = null, application: ApplicationData) {
        val actionsData = buildJsonObject {
            put("reason", reason)
        }.toString()

        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID, Actions.ACTIONS.VALUE1
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.LEVEL_DELETE, levelId, JSONB.valueOf(actionsData)
        ).awaitSingle()
    }

    suspend fun insertLevelRate(user: ActionsUserIdentifier, levelId: Int, stars: Int? = null, difficulty: DifficultyType? = null, rating: Int? = null, hostPoints: Boolean? = null, application: ApplicationData) {
        val actionsData = buildJsonObject {
            if (stars != null) put("stars", stars)
            if (difficulty != null) put("difficulty", difficulty.description)
            if (rating != null) put("rating", rating)
            if (hostPoints != null) put("disable_points", hostPoints)
        }.toString()

        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID, Actions.ACTIONS.VALUE1
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.LEVEL_RATE, levelId, JSONB.valueOf(actionsData),
        ).awaitSingle()
    }

    suspend fun insertLevelSharePoints(user: ActionsUserIdentifier, levelId: Int, targetUser: Int, application: ApplicationData) {
        val actionsData = buildJsonObject {
            put("target", targetUser)
        }.toString()

        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID, Actions.ACTIONS.VALUE1
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.SHARE_POINTS, levelId, JSONB.valueOf(actionsData),
        ).awaitSingle()
    }

    suspend fun insertLevelClearSharePoints(user: ActionsUserIdentifier, levelId: Int, application: ApplicationData) {
        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.CLEAR_SHARED_POINTS, levelId
        ).awaitSingle()
    }

    private suspend fun insertLevelEdit(user: ActionsUserIdentifier, levelId: Int, dataPre: JsonObject, dataPost: JsonObject, application: ApplicationData) {
        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID,
            Actions.ACTIONS.VALUE1, Actions.ACTIONS.VALUE2,
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.LEVEL_EDIT, levelId,
            JSONB.valueOf(dataPre.toString()), JSONB.valueOf(dataPost.toString())
        ).awaitSingle()
    }

    suspend fun insertLevelChangeAccount(user: ActionsUserIdentifier, levelId: Int, targetUser: Int, originalUser: Int, application: ApplicationData) {
        val actionsPreData = buildJsonObject {
            put("author", originalUser)
        }

        val actionsPostData = buildJsonObject {
            put("author", targetUser)
        }

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData, application)
    }

    suspend fun insertLevelRename(user: ActionsUserIdentifier, levelId: Int, originalName: String, newName: String, application: ApplicationData) {
        val actionsPreData = buildJsonObject {
            put("name", originalName)
        }

        val actionsPostData = buildJsonObject {
            put("name", newName)
        }

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData, application)
    }

    suspend fun insertLevelPasswordChange(user: ActionsUserIdentifier, levelId: Int, originalPass: Int, newPass: Int, application: ApplicationData) {
        val actionsPreData = buildJsonObject {
            put("password", originalPass)
        }

        val actionsPostData = buildJsonObject {
            put("password", newPass)
        }

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData, application)
    }

    suspend fun insertLevelSongChange(user: ActionsUserIdentifier, levelId: Int, originalSong: Int, newSong: Int, application: ApplicationData) {
        val actionsPreData = buildJsonObject {
            put("song_id", originalSong)
        }

        val actionsPostData = buildJsonObject {
            put("song_id", newSong)
        }

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData, application)
    }

    suspend fun insertLevelDescriptionChange(user: ActionsUserIdentifier, levelId: Int, original: String, new: String, application: ApplicationData) {
        val actionsPreData = buildJsonObject {
            put("description", original)
        }

        val actionsPostData = buildJsonObject {
            put("description", new)
        }

        insertLevelEdit(user, levelId, actionsPreData, actionsPostData, application)
    }

    suspend fun insertLevelPublicityChange(user: ActionsUserIdentifier, levelId: Int, unlisted: Boolean, application: ApplicationData) {
        val actionsPreData = buildJsonObject {
            put("unlisted", unlisted)
        }

        val inet = Inet.inet(user.ip)
        application.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID,
            Actions.ACTIONS.VALUE1,
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.LEVEL_PUBLICITY, levelId,
            JSONB.valueOf(actionsPreData.toString()),
        ).awaitSingle()
    }

    suspend fun updateTaskTime(name: String, application: ApplicationData) {
        val now = OffsetDateTime.now()
        application.dsl.insertInto(Tasks.TASKS,
            Tasks.TASKS.NAME, Tasks.TASKS.LAST_EXECUTED)
            .values(name, now)
            .onConflict()
            .doUpdate()
            .set(Tasks.TASKS.LAST_EXECUTED, now)
            .awaitSingle()
    }

    private suspend fun getLevelStats(application: ApplicationData): LevelStats {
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

    private suspend fun getAccountsStats(application: ApplicationData): AccountStats {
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

    private suspend fun getCommentsStats(application: ApplicationData): CommentStats {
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

    private suspend fun getLeaderboardsStats(application: ApplicationData): LeaderboardStats {
        val leaderboardSums = application.dsl.select(
            count().filterWhere(Bans.BANS.TYPE.isNull),
            count().filterWhere(Bans.BANS.TYPE.isNotNull),
            sum(Users.USERS.STARS).filterWhere(Bans.BANS.TYPE.isNull),
            sum(Users.USERS.COINS).filterWhere(Bans.BANS.TYPE.isNull),
            sum(Users.USERS.DEMONS).filterWhere(Bans.BANS.TYPE.isNull),
        )
            .from(Users.USERS)
            .leftJoin(Bans.BANS)
            .on(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD)))
            .awaitSingle()

        val totalPoints = application.dsl.select(
            sum(Users.USERS.POINTS),
        )
            .from(Users.USERS)
            .leftJoin(Bans.BANS)
            .on(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.CREATOR)))
            .where(Bans.BANS.TYPE.isNull)
            .awaitSingle().value1()


        return LeaderboardStats(
            unbanned = leaderboardSums.get(0) as Int,
            banned = leaderboardSums.get(1) as Int,
            starsCollected = (leaderboardSums.get(2) as BigDecimal).toInt(),
            coinsCollected = (leaderboardSums.get(3) as BigDecimal).toInt(),
            demonsCompleted = (leaderboardSums.get(4) as BigDecimal).toInt(),
            pointsRewarded = totalPoints.toInt()
        )
    }

    suspend fun getStatsShort(toFetch: Collection<ShortStatTypes>, application: ApplicationData): Map<ShortStatTypes, Int> {
        // for the purposes of time measurement, we always fetch stats
        val leaderboardStats = this.getLeaderboardsStats(application)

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

    suspend fun getFullStats(application: ApplicationData): ApiStats {
        return ApiStats(
            level = this.getLevelStats(application),
            account = this.getAccountsStats(application),
            comment = this.getCommentsStats(application),
            leaderboard = this.getLeaderboardsStats(application)
        )
    }

    enum class WebhookType {
        PUBLIC_ACTIONS,
        SENDS,
        MOD_ACTIONS
    }

    suspend fun postGenericWebhook(type: WebhookType, title: String, details: String, actionBy: RateWebhookActionBy, accentColor: Int? = null, application: ApplicationData) {
        val url = when (type) {
            WebhookType.PUBLIC_ACTIONS -> application.webhookConfig.publicActionsUrl
            WebhookType.SENDS -> application.webhookConfig.sendsUrl
            WebhookType.MOD_ACTIONS -> application.webhookConfig.actionsUrl
        } ?: return

        val container = ContainerComponent(
            listOf(TextDisplayComponent(
                "## $title\n$details\n-# Performed by ${actionBy.name} (${actionBy.id})"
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

    suspend fun postRateWebhook(
        action: ActionType,
        level: RateWebhookLevel,
        song: RateWebhookSong,
        actionBy: RateWebhookActionBy,
        reason: String? = null,
        application: ApplicationData
    ) {
        val url = if (action == ActionType.SEND) application.webhookConfig.sendsUrl else application.webhookConfig.publicActionsUrl
        if (url == null) {
            return
        }

        val payload = Json.encodeToString(
            createRateWebhook(action, level, song, actionBy, reason, application.webhookConfig.emotes)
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