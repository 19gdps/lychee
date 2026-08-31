package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiReport
import dev.xyze.lychee.api.models.ApiSend
import dev.xyze.lychee.api.models.DifficultyType
import dev.xyze.lychee.api.models.LengthType
import dev.xyze.lychee.api.models.Paginated
import dev.xyze.lychee.utils.webhook.ActionType
import dev.xyze.lychee.utils.webhook.RateWebhookActionBy
import dev.xyze.lychee.utils.webhook.RateWebhookLevel
import dev.xyze.lychee.utils.webhook.RateWebhookSong
import dev.xyze.lychee.utils.webhook.RatingType
import dev.xyze.lychee.utils.webhook.getMainSongInfo
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.impl.DSL
import org.jooq.kotlin.coroutines.transactionCoroutine
import org.jooq.lychee.enums.LevelActionTypes
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.AuthAttempts
import org.jooq.lychee.tables.CommentActions
import org.jooq.lychee.tables.LevelActions
import org.jooq.lychee.tables.LevelData
import org.jooq.lychee.tables.LevelSends
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.time.OffsetDateTime
import kotlin.time.toKotlinInstant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.toKotlinUuid

object LevelActionsManager {
    context(application: ApplicationData)
    private suspend fun hasActionForType(
        levelId: Int,
        ip: InetAddress,
        userId: Int?,
        type: LevelActionTypes,
    ): Boolean {
        if (!LevelsManager.checkLevelExists(levelId)) {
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

    context(application: ApplicationData)
    suspend fun likeLevel(levelId: Int, isLike: Boolean, ip: InetAddress, userId: Int?, registered: Boolean) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.LIKE)) {
            return
        }

        if (!registered) {
            val timeCheck = OffsetDateTime.now().minusHours(1)
            val timeCount = application.dsl.selectCount()
                .from(LevelActions.LEVEL_ACTIONS)
                .leftJoin(Accounts.ACCOUNTS)
                    .on(LevelActions.LEVEL_ACTIONS.USER_ID.eq(Accounts.ACCOUNTS.USER_ID))
                .where(LevelActions.LEVEL_ACTIONS.TIMESTAMP.ge(timeCheck))
                .and(LevelActions.LEVEL_ACTIONS.TYPE.eq(LevelActionTypes.LIKE))
                .and(Accounts.ACCOUNTS.USER_ID.isNull)
                .awaitSingle().value1()

            if (timeCount > 5) {
                return
            }
        }

        val inet = Inet.inet(ip)
        val value = if (isLike) 1 else -1

        application.analyticsRegistry?.counter("user.stats", "type", "level_like")?.increment()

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

    context(application: ApplicationData)
    suspend fun addLevelDownload(levelId: Int, ip: InetAddress, userId: Int?) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.DOWNLOAD)) {
            return
        }

        val inet = Inet.inet(ip)

        application.analyticsRegistry?.counter("user.stats", "type", "level_download")?.increment()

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

    context(application: ApplicationData)
    suspend fun addLevelReport(levelId: Int, ip: InetAddress, userId: Int?) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.REPORT)) {
            return
        }

        val inet = Inet.inet(ip)

        application.analyticsRegistry?.counter("user.stats", "type", "level_report")?.increment()

        application.dsl.insertInto(
            LevelActions.LEVEL_ACTIONS,
            LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
            LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
            LevelActions.LEVEL_ACTIONS.USER_ID)
            .values(levelId, 1, LevelActionTypes.REPORT, inet, userId)
            .awaitSingle()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.LAST_REPORTED, DSL.currentOffsetDateTime())
            .set(Levels.LEVELS.REPORT_COUNT, Levels.LEVELS.REPORT_COUNT.plus(1))
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun suggestLevelDifficulty(levelId: Int, rating: Int, ip: InetAddress, userId: Int?) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.DIFFICULTY)) {
            return
        }

        val inet = Inet.inet(ip)

        application.analyticsRegistry?.counter("user.stats", "type", "level_difficulty")?.increment()

        application.dsl.insertInto(
            LevelActions.LEVEL_ACTIONS,
            LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
            LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
            LevelActions.LEVEL_ACTIONS.USER_ID)
            .values(levelId, rating, LevelActionTypes.DIFFICULTY, inet, userId)
            .awaitSingle()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.DIFFICULTY_VOTES, Levels.LEVELS.DIFFICULTY_VOTES.plus(1))
            .set(Levels.LEVELS.DIFFICULTY_VOTES_SUM, Levels.LEVELS.DIFFICULTY_VOTES_SUM.plus(rating))
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun suggestLevelStars(levelId: Int, rating: Int, ip: InetAddress, userId: Int?) {
        if (this.hasActionForType(levelId, ip, userId, LevelActionTypes.STARS)) {
            return
        }

        val inet = Inet.inet(ip)

        application.analyticsRegistry?.counter("user.stats", "type", "level_stars")?.increment()

        application.dsl.insertInto(
            LevelActions.LEVEL_ACTIONS,
            LevelActions.LEVEL_ACTIONS.LEVEL_ID, LevelActions.LEVEL_ACTIONS.VALUE,
            LevelActions.LEVEL_ACTIONS.TYPE, LevelActions.LEVEL_ACTIONS.IP,
            LevelActions.LEVEL_ACTIONS.USER_ID)
            .values(levelId, rating, LevelActionTypes.STARS, inet, userId)
            .awaitSingle()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.STAR_VOTES, Levels.LEVELS.STAR_VOTES.plus(1))
            .set(Levels.LEVELS.STAR_VOTES_SUM, Levels.LEVELS.STAR_VOTES_SUM.plus(rating))
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    data class SendLevelParams(
        val difficulty: Int,
        val demon: Boolean,
        val auto: Boolean,
        val stars: Int,
        val rating: Int,
        val reason: String?
    )

    context(application: ApplicationData)
    suspend fun sendLevel(levelId: Int, accountId: Int, ip: InetAddress, params: SendLevelParams): Boolean {
        val rateCheck = application.dsl.select(Levels.LEVELS.LAST_SENT, Levels.LEVELS.STARS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val wasSent = rateCheck.value1() != null || (rateCheck.value2() ?: 0) > 0

        application.analyticsRegistry?.counter("user.stats", "type", "level_send")?.increment()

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

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.LAST_SENT, DSL.currentOffsetDateTime())
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        return !wasSent
    }

    context(application: ApplicationData)
    suspend fun createGenericUpdateWebhook(
        byAccount: Int,
        levelId: Int,
        commandName: String,
        commandAction: String,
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
        )
    }

    context(application: ApplicationData)
    suspend fun createRateUpdateWebhook(
        byAccount: Int,
        levelId: Int,
        difficulty: DifficultyType,
        stars: Int,
        rating: RatingType,
        reason: String?,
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

        val difficultyName = if (difficulty == DifficultyType.NA) "N/A"
            else difficulty.description.replaceFirstChar { it.uppercase() }

        val ratingName = when (rating) {
            RatingType.NONE if stars == 0 -> "Unrated"
            RatingType.NONE -> "Rated"
            RatingType.FEATURE -> "Featured"
            RatingType.SUPER -> "Super'd"
        }

        val toolsUrl = application.generalConfig.toolsPageUrl
        val levelLink = "([$levelId](${toolsUrl}/levels/${levelId}))"

        ActionsManager.postGenericWebhook(
            ActionsManager.WebhookType.PUBLIC_ACTIONS,
            "Command - Rate",
            "_${levelName}_ by $author $levelLink was rerated to ${stars}* $difficultyName ($ratingName)\nReason: $reasonText",
            actionBy = RateWebhookActionBy(
                name = byName,
                id = byAccount
            ),
        )
    }

    context(application: ApplicationData)
    suspend fun createResendWebhook(
        byAccount: Int,
        levelId: Int,
        difficulty: DifficultyType,
        stars: Int,
        rating: RatingType,
        reason: String?,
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

        val difficultyName = if (difficulty == DifficultyType.NA) "N/A"
            else difficulty.description.replaceFirstChar { it.uppercase() }

        val ratingName = when (rating) {
            RatingType.NONE if stars == 0 -> "Unrated"
            RatingType.NONE -> "Rated"
            RatingType.FEATURE -> "Featured"
            RatingType.SUPER -> "Super'd"
        }

        val toolsUrl = application.generalConfig.toolsPageUrl
        val levelLink = "([$levelId](${toolsUrl}/levels/${levelId}))"

        ActionsManager.postGenericWebhook(
            ActionsManager.WebhookType.SENDS,
            "Command - Send",
            "_${levelName}_ by $author $levelLink was sent for ${stars}* $difficultyName ($ratingName)\nReason: $reasonText",
            actionBy = RateWebhookActionBy(
                name = byName,
                id = byAccount
            ),
        )
    }

    context(application: ApplicationData)
    suspend fun createRateWebhook(
        action: ActionType,
        byAccount: Int,
        levelId: Int,
        difficulty: DifficultyType,
        stars: Int,
        rating: RatingType,
        reason: String?,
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

        val length = LengthType.fromGJValue(levelRecord.get(LevelData.LEVEL_DATA.LENGTH) ?: 0)

        val audioTrack = levelRecord.get(LevelData.LEVEL_DATA.AUDIO_TRACK) ?: 0
        val song = if (audioTrack != 0) {
            getMainSongInfo(audioTrack+1)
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
        )
    }

    @OptIn(ExperimentalUuidApi::class)
    context(application: ApplicationData)
    suspend fun getSends(page: Int, count: Int): Paginated<ApiSend> {
        val data = application.dsl.select(
            LevelSends.LEVEL_SENDS.SEND_ID,
            LevelSends.LEVEL_SENDS.TIMESTAMP,
            LevelSends.LEVEL_SENDS.ACCOUNT_ID,
            LevelSends.LEVEL_SENDS.LEVEL_ID,
            LevelSends.LEVEL_SENDS.DIFFICULTY,
            LevelSends.LEVEL_SENDS.DEMON,
            LevelSends.LEVEL_SENDS.AUTO,
            LevelSends.LEVEL_SENDS.STARS,
            LevelSends.LEVEL_SENDS.RATING,
            LevelSends.LEVEL_SENDS.REASON,
            Users.USERS.USER_ID,
            Users.USERS.NAME,
        ).from(LevelSends.LEVEL_SENDS)
            .join(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.ACCOUNT_ID.eq(LevelSends.LEVEL_SENDS.ACCOUNT_ID))
            .join(Users.USERS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .orderBy(LevelSends.LEVEL_SENDS.TIMESTAMP.desc())
            .limit(count)
            .offset(page * count)
            .map {
                ApiSend(
                    id = it.get(LevelSends.LEVEL_SENDS.SEND_ID)!!.toKotlinUuid(),
                    time = it.get(LevelSends.LEVEL_SENDS.TIMESTAMP)!!.toInstant().toKotlinInstant(),
                    byUserId = it.get(Users.USERS.USER_ID)!!,
                    byUsername = it.get(Users.USERS.NAME)!!,
                    level = it.get(LevelSends.LEVEL_SENDS.LEVEL_ID)!!,
                    difficulty = it.get(LevelSends.LEVEL_SENDS.DIFFICULTY)!!,
                    demon = it.get(LevelSends.LEVEL_SENDS.DEMON)!!,
                    auto = it.get(LevelSends.LEVEL_SENDS.AUTO)!!,
                    stars = it.get(LevelSends.LEVEL_SENDS.STARS)!!,
                    rating = it.get(LevelSends.LEVEL_SENDS.RATING)!!,
                    reason = it.get(LevelSends.LEVEL_SENDS.REASON)
                )
            }

        val count = application.dsl.selectCount()
            .from(LevelSends.LEVEL_SENDS)
            .awaitSingle().value1()

        return Paginated(data, count)
    }

    context(application: ApplicationData)
    suspend fun getMostReported(page: Int, count: Int): Paginated<ApiReport> {
        val data = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, Levels.LEVELS.REPORT_COUNT
        ).from(Levels.LEVELS)
            .where(Levels.LEVELS.REPORT_COUNT.greaterThan(0))
            .orderBy(Levels.LEVELS.REPORT_COUNT.desc())
            .limit(count)
            .offset(page * count)
            .map {
                ApiReport(it.value1()!!, it.value2()!!)
            }

        val count = application.dsl.selectCount()
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.REPORT_COUNT.greaterThan(0))
            .awaitSingle().value1()

        return Paginated(data, count)
    }

    context(application: ApplicationData)
    suspend fun cleanOldActions() {
        val timestamp = OffsetDateTime.now().minusYears(1)

        application.dsl.deleteFrom(LevelActions.LEVEL_ACTIONS)
            .where(LevelActions.LEVEL_ACTIONS.TIMESTAMP.le(timestamp))
            .awaitSingle()

        application.dsl.deleteFrom(CommentActions.COMMENT_ACTIONS)
            .where(CommentActions.COMMENT_ACTIONS.TIMESTAMP.le(timestamp))
            .awaitSingle()

        application.dsl.deleteFrom(AuthAttempts.AUTH_ATTEMPTS)
            .where(AuthAttempts.AUTH_ATTEMPTS.TIMESTAMP.le(timestamp))
            .awaitSingle()
    }
}