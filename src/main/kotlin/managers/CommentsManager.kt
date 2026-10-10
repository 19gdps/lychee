package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiComment
import dev.xyze.lychee.api.models.ApiUser
import dev.xyze.lychee.api.models.Paginated
import dev.xyze.lychee.utils.ExpiringMap
import dev.xyze.lychee.utils.commands.CommandUserInfo
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.JoinType
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.kotlin.coroutines.transactionCoroutine
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.CommentActions
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import kotlin.math.max
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toKotlinInstant

object CommentsManager {
    private fun mapRecord(record: Record) = ApiComment(
            levelId = record.getValue(Comments.COMMENTS.LEVEL_ID)!!,
            body = record.getValue(Comments.COMMENTS.BODY)!!,
            author = ApiUser(
                id = record.getValue(Comments.COMMENTS.AUTHOR_ID)!!,
                accountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID),
                name = record.getValue(Users.USERS.NAME)!!,
                icon = record.getValue(Users.USERS.ICON)!!,
                iconType = record.getValue(Users.USERS.ICON_TYPE)!!,
                color = record.getValue(Users.USERS.COLOR1)!!,
                color2 = record.getValue(Users.USERS.COLOR2)!!,
                color3 = record.getValue(Users.USERS.COLOR3)!!,
                special = record.getValue(Users.USERS.SPECIAL)!!,
                permissionLevel = record.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL),
            ),
            likes = record.getValue(Comments.COMMENTS.LIKES)!!,
            id = record.getValue(Comments.COMMENTS.COMMENT_ID)!!,
            hidden = record.getValue(Comments.COMMENTS.HIDDEN)!!,
            percent = record.getValue(Comments.COMMENTS.PERCENT)!!,
            created = record.getValue(Comments.COMMENTS.TIMESTAMP)!!.toInstant().toKotlinInstant(),
        )

    context(application: ApplicationData)
    suspend fun uploadComment(levelId: Int, authorId: Int, comment: String, percent: Int, ip: InetAddress): Long {
        val inet = Inet.inet(ip)

        if (!LevelsManager.checkLevelExists(levelId)) {
            return -1
        }

        application.analyticsRegistry?.counter("user.stats", "type", "comment_upload")?.increment()

        return application.dsl.insertInto(
            Comments.COMMENTS,
            Comments.COMMENTS.LEVEL_ID, Comments.COMMENTS.AUTHOR_ID,
            Comments.COMMENTS.BODY, Comments.COMMENTS.IP, Comments.COMMENTS.PERCENT
        )
            .values(levelId, authorId, comment, inet, percent)
            .returning(Comments.COMMENTS.COMMENT_ID)
            .awaitSingle().commentId ?: -1
    }

    context(application: ApplicationData)
    private suspend fun checkCommentExists(commentId: Long): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Comments.COMMENTS)
                    .where(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    private suspend fun hasLikedComment(commentId: Long, ip: InetAddress, userId: Int?): Boolean {
        if (!this.checkCommentExists(commentId)) {
            return true
        }

        val inet = Inet.inet(ip)

        if (userId != null) {
            return application.dsl.select(
                DSL.exists(
                    application.dsl.selectOne().from(CommentActions.COMMENT_ACTIONS)
                        .where(CommentActions.COMMENT_ACTIONS.COMMENT_ID.eq(commentId))
                        .and(
                            CommentActions.COMMENT_ACTIONS.USER_ID.eq(userId)
                                .or(CommentActions.COMMENT_ACTIONS.IP.eq(inet))
                        )
                )
            ).awaitSingle().value1()
        }

        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(CommentActions.COMMENT_ACTIONS)
                    .where(CommentActions.COMMENT_ACTIONS.COMMENT_ID.eq(commentId))
                    .and(CommentActions.COMMENT_ACTIONS.IP.eq(inet))
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun likeComment(commentId: Long, isLike: Boolean, ip: InetAddress, userId: Int?) {
        if (this.hasLikedComment(commentId, ip, userId)) {
            return
        }

        val inet = Inet.inet(ip)

        application.analyticsRegistry?.counter("user.stats", "type", "comment_like")?.increment()

        application.dsl.transactionCoroutine { trx ->
            trx.dsl().insertInto(
                CommentActions.COMMENT_ACTIONS,
                CommentActions.COMMENT_ACTIONS.COMMENT_ID, CommentActions.COMMENT_ACTIONS.IS_LIKE,
                CommentActions.COMMENT_ACTIONS.IP, CommentActions.COMMENT_ACTIONS.USER_ID)
                .values(commentId, isLike, inet, userId)
                .awaitSingle()

            val value = if (isLike) 1 else -1
            trx.dsl().update(Comments.COMMENTS)
                .set(Comments.COMMENTS.LIKES, Comments.COMMENTS.LIKES.plus(value))
                .where(Comments.COMMENTS.COMMENT_ID.eq(commentId))
                .awaitSingle()
        }
    }

    context(application: ApplicationData)
    suspend fun canDeleteComment(levelId: Int, commentId: Long, userId: Int): Boolean {
        if (!LevelsManager.checkLevelExists(levelId)) {
            return false
        }

        val commentAuthor = getCommentAuthor(levelId, commentId) ?: return false
        return commentAuthor == userId || LevelsManager.hasCreatedLevel(levelId, userId)
    }

    context(application: ApplicationData)
    suspend fun getCommentAuthor(levelId: Int, commentId: Long): Int? {
        return application.dsl.select(Comments.COMMENTS.AUTHOR_ID)
            .from(Comments.COMMENTS)
            .where(Comments.COMMENTS.LEVEL_ID.eq(levelId))
            .and(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            .awaitFirstOrNull()?.value1()
    }

    context(application: ApplicationData)
    suspend fun deleteComment(commentId: Long) {
        application.analyticsRegistry?.counter("user.stats", "type", "comment_delete")?.increment()

        application.dsl.deleteFrom(Comments.COMMENTS)
            .where(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            .awaitSingle()
    }

    context(_: ApplicationData)
    suspend fun dispatchCommand(command: String, userInfo: CommandUserInfo): Boolean {
        if (command.isBlank()) {
            return false
        }

        val parts = command.split( " ")

        val name = parts.first()
        val args = parts.drop(1)

        return LevelsManager.dispatchCommand(name, args, userInfo)
    }

    enum class CommentSearchSort {
        TIMESTAMP, BODY, USER_ID, USER_NAME, LEVEL_ID, LIKES;
    }

    data class AdvancedSearchParams(
        val require: List<String> = emptyList(),
        val requireNot: List<String> = emptyList(),
        val users: List<Int> = emptyList(),
        val excludeUsers: List<Int> = emptyList(),
        val levels: List<Int> = emptyList(),
        val excludeHidden: Boolean = false,
        val total: Int = 10,
        val page: Int = 0,
        val sort: CommentSearchSort = CommentSearchSort.TIMESTAMP,
        val ascending: Boolean = false,
    )

    context(application: ApplicationData)
    fun buildAdvancedSearchQuery(params: AdvancedSearchParams, count: Boolean): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Comments.COMMENTS)

        if (count) {
            query.addSelect(DSL.count())
        } else {
            query.addSelect(
                Comments.COMMENTS.BODY,
                Comments.COMMENTS.AUTHOR_ID,
                Comments.COMMENTS.LIKES,
                Comments.COMMENTS.COMMENT_ID,
                Comments.COMMENTS.LEVEL_ID,
                Comments.COMMENTS.HIDDEN,
                Comments.COMMENTS.TIMESTAMP,
                Comments.COMMENTS.PERCENT,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Accounts.ACCOUNTS.PERMISSION_LEVEL,
                Users.USERS.NAME,
                Users.USERS.ICON, Users.USERS.ICON_TYPE,
                Users.USERS.COLOR1, Users.USERS.COLOR2, Users.USERS.COLOR3,
                Users.USERS.SPECIAL,
            )
            query.addJoin(Users.USERS, Users.USERS.USER_ID.eq(Comments.COMMENTS.AUTHOR_ID))
            query.addJoin(Accounts.ACCOUNTS, JoinType.LEFT_OUTER_JOIN,
                Accounts.ACCOUNTS.USER_ID.eq(Comments.COMMENTS.AUTHOR_ID))
        }

        if (params.users.isNotEmpty()) {
            if (params.users.size == 1) {
                query.addConditions(Comments.COMMENTS.AUTHOR_ID.eq(params.users.first()))
            } else {
                query.addConditions(Comments.COMMENTS.AUTHOR_ID.`in`(params.users))
            }
        }

        if (params.excludeUsers.isNotEmpty()) {
            if (params.excludeUsers.size == 1) {
                query.addConditions(Comments.COMMENTS.AUTHOR_ID.notEqual(params.excludeUsers.first()))
            } else {
                query.addConditions(Comments.COMMENTS.AUTHOR_ID.notIn(params.excludeUsers))
            }
        }

        if (params.levels.isNotEmpty()) {
            if (params.levels.size == 1) {
                query.addConditions(Comments.COMMENTS.LEVEL_ID.eq(params.levels.first()))
            } else {
                query.addConditions(Comments.COMMENTS.LEVEL_ID.`in`(params.levels))
            }
        }

        for (required in params.require) {
            query.addConditions(Comments.COMMENTS.BODY
                .containsIgnoreCase(required))
        }

        for (requiredNot in params.requireNot) {
            query.addConditions(Comments.COMMENTS.BODY
                .containsIgnoreCase(requiredNot).not())
        }

        if (params.excludeHidden) {
            query.addConditions(Comments.COMMENTS.HIDDEN.eq(false))
        }

        if (!count) {
            query.addLimit(params.total)
            query.addOffset(max(params.total * params.page, 0))

            val sortBy = when (params.sort) {
                CommentSearchSort.TIMESTAMP -> Comments.COMMENTS.TIMESTAMP
                CommentSearchSort.BODY -> Comments.COMMENTS.BODY
                CommentSearchSort.USER_ID -> Comments.COMMENTS.AUTHOR_ID
                CommentSearchSort.USER_NAME -> Users.USERS.NAME
                CommentSearchSort.LEVEL_ID -> Comments.COMMENTS.LEVEL_ID
                CommentSearchSort.LIKES -> Comments.COMMENTS.LIKES
            }

            if (params.ascending) {
                query.addOrderBy(sortBy.asc(), Comments.COMMENTS.COMMENT_ID.asc())
            } else {
                query.addOrderBy(sortBy.desc(), Comments.COMMENTS.COMMENT_ID.desc())
            }
        }

        return query
    }

    context(_: ApplicationData)
    suspend fun advancedSearch(params: AdvancedSearchParams): Paginated<ApiComment> {
        val totalCount = buildAdvancedSearchQuery(params, true)
            .awaitSingle().get(0, Int::class.java)

        if (totalCount == 0) {
            return Paginated(emptyList(), 0)
        }

        val comments = buildAdvancedSearchQuery(params, false)
            .map(::mapRecord)

        return Paginated(comments, totalCount)
    }

    context(application: ApplicationData)
    suspend fun deleteInList(list: List<Long>) {
        application.dsl.deleteFrom(Comments.COMMENTS)
            .where(Comments.COMMENTS.COMMENT_ID.`in`(list))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun hideInList(list: List<Long>, hide: Boolean) {
        application.dsl.update(Comments.COMMENTS)
            .set(Comments.COMMENTS.HIDDEN, hide)
            .where(Comments.COMMENTS.COMMENT_ID.`in`(list))
            .awaitSingle()
    }

    private data class EphemeralCommentKey(val userId: Int, val levelId: Int, val ip: InetAddress)

    private val ephemeralComments: ExpiringMap<EphemeralCommentKey, String> = ExpiringMap(5.minutes)

    fun addEphemeralComment(userId: Int, levelId: Int, ip: InetAddress, comment: String) {
        val commentKey = EphemeralCommentKey(userId, levelId, ip)
        ephemeralComments.put(commentKey, comment)
    }

    context(application: ApplicationData)
    suspend fun checkEphemeralComment(userId: Int, levelId: Int, ip: InetAddress): ApiComment? {
        val commentKey = EphemeralCommentKey(userId, levelId, ip)
        val comment = ephemeralComments.get(commentKey) ?: return null

        ephemeralComments.remove(commentKey)

        return getEphemeralCommentObject(comment)
    }

    context(application: ApplicationData)
    suspend fun getEphemeralCommentObject(comment: String): ApiComment {
        val systemUser = UsersManager.getSystemUser()

        return ApiComment(
            // i forgot 1.9 hardcodes -1 as a deleted comment
            id = -100,
            levelId = 0,
            author = ApiUser(
                id = systemUser.userId,
                accountId = systemUser.accountId,
                name = systemUser.userName,
                icon = 0,
                iconType = 0,
                color = 0,
                color2 = 3,
                color3 = 0,
                special = 0,
                permissionLevel = 3,
            ),
            body = comment,
            likes = 0,
            hidden = false,
            percent = 0,
            created = Clock.System.now(),
        )
    }
}