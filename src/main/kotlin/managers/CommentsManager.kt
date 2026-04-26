package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiComment
import dev.xyze.lychee.api.models.ApiCommentsSearchResponse
import dev.xyze.lychee.api.models.ApiUser
import dev.xyze.lychee.utils.commands.CommandUserInfo
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.JoinType
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.kotlin.coroutines.transactionCoroutine
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Bans
import org.jooq.lychee.tables.CommentActions
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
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

    suspend fun getComments(levelId: Int, page: Int, mode: Boolean, application: ApplicationData): ApiCommentsSearchResponse {
        if (!LevelsManager.checkLevelExists(levelId, application)) {
            return ApiCommentsSearchResponse(
                comments = emptyList(),
                count = 0
            )
        }

        val sortType = if (mode) CommentSearchSort.LIKES else CommentSearchSort.TIMESTAMP

        return advancedSearch(
            AdvancedSearchParams(
                levels = listOf(levelId),
                page = page,
                total = 10,
                sort = sortType,
                excludeHidden = true,
            ),
            application
        )
    }

    suspend fun uploadComment(levelId: Int, authorId: Int, comment: String, percent: Int, ip: InetAddress, application: ApplicationData): Long {
        val inet = Inet.inet(ip)

        val isBanned = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Bans.BANS)
                    .where(
                        Bans.BANS.USER_ID.eq(authorId)
                            .and(Bans.BANS.TYPE.eq(BanTypes.COMMENT))
                    )
            )
        ).awaitSingle().value1()
        if (isBanned) {
            return -10
        }

        if (!LevelsManager.checkLevelExists(levelId, application)) {
            return -1
        }

        return application.dsl.insertInto(
            Comments.COMMENTS,
            Comments.COMMENTS.LEVEL_ID, Comments.COMMENTS.AUTHOR_ID,
            Comments.COMMENTS.BODY, Comments.COMMENTS.IP, Comments.COMMENTS.PERCENT
        )
            .values(levelId, authorId, comment, inet, percent)
            .returning(Comments.COMMENTS.COMMENT_ID)
            .awaitSingle().commentId ?: -1
    }

    private suspend fun checkCommentExists(commentId: Long, application: ApplicationData): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Comments.COMMENTS)
                    .where(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            )
        ).awaitSingle().value1()
    }

    private suspend fun hasLikedComment(commentId: Long, ip: InetAddress, userId: Int?, application: ApplicationData): Boolean {
        if (!this.checkCommentExists(commentId, application)) {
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

    suspend fun likeComment(commentId: Long, isLike: Boolean, ip: InetAddress, userId: Int?, application: ApplicationData) {
        if (this.hasLikedComment(commentId, ip, userId, application)) {
            return
        }

        val inet = Inet.inet(ip)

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

    suspend fun canDeleteComment(levelId: Int, commentId: Long, userId: Int, application: ApplicationData): Boolean {
        if (!LevelsManager.checkLevelExists(levelId, application)) {
            return false
        }

        val commentAuthor = application.dsl.select(Comments.COMMENTS.AUTHOR_ID)
            .where(Comments.COMMENTS.LEVEL_ID.eq(levelId))
            .and(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            .awaitFirstOrNull()?.value1() ?: return false
        if (commentAuthor == userId) {
            return true
        }

        return LevelsManager.hasCreatedLevel(levelId, userId, application)
    }

    suspend fun deleteComment(commentId: Long, application: ApplicationData) {
        application.dsl.deleteFrom(Comments.COMMENTS)
            .where(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            .awaitSingle()
    }

    suspend fun dispatchCommand(command: String, userInfo: CommandUserInfo, application: ApplicationData): Boolean {
        if (command.isBlank()) {
            return false
        }

        val parts = command.split( " ")

        val name = parts.first()
        val args = parts.drop(1)

        return LevelsManager.dispatchCommand(name, args, userInfo, application)
    }

    enum class CommentSearchSort {
        TIMESTAMP, BODY, USER_ID, USER_NAME, LEVEL_ID, LIKES;
    }

    data class AdvancedSearchParams(
        val require: List<String> = emptyList(),
        val requireNot: List<String> = emptyList(),
        val users: List<Int> = emptyList(),
        val levels: List<Int> = emptyList(),
        val excludeHidden: Boolean = false,
        val total: Int = 10,
        val page: Int = 0,
        val sort: CommentSearchSort = CommentSearchSort.TIMESTAMP,
        val ascending: Boolean = false,
    )

    fun buildAdvancedSearchQuery(params: AdvancedSearchParams, count: Boolean, application: ApplicationData): SelectQuery<Record> {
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
            query.addOffset(params.total * params.page)

            val sortBy = when (params.sort) {
                CommentSearchSort.TIMESTAMP -> Comments.COMMENTS.TIMESTAMP
                CommentSearchSort.BODY -> Comments.COMMENTS.BODY
                CommentSearchSort.USER_ID -> Comments.COMMENTS.AUTHOR_ID
                CommentSearchSort.USER_NAME -> Users.USERS.NAME
                CommentSearchSort.LEVEL_ID -> Comments.COMMENTS.LEVEL_ID
                CommentSearchSort.LIKES -> Comments.COMMENTS.LIKES
            }

            if (params.ascending) {
                query.addOrderBy(sortBy.asc())
            } else {
                query.addOrderBy(sortBy.desc())
            }
        }

        return query
    }

    suspend fun advancedSearch(params: AdvancedSearchParams, application: ApplicationData): ApiCommentsSearchResponse {
        val totalCount = buildAdvancedSearchQuery(params, true, application)
            .awaitSingle().get(0, Int::class.java)

        if (totalCount == 0) {
            return ApiCommentsSearchResponse(emptyList(), 0)
        }

        val comments = buildAdvancedSearchQuery(params, false, application)
            .map(::mapRecord)

        return ApiCommentsSearchResponse(comments, totalCount)
    }

    suspend fun deleteInList(list: List<Long>, application: ApplicationData) {
        application.dsl.deleteFrom(Comments.COMMENTS)
            .where(Comments.COMMENTS.COMMENT_ID.`in`(list))
            .awaitSingle()
    }

    suspend fun hideInList(list: List<Long>, hide: Boolean, application: ApplicationData) {
        application.dsl.update(Comments.COMMENTS)
            .set(Comments.COMMENTS.HIDDEN, hide)
            .where(Comments.COMMENTS.COMMENT_ID.`in`(list))
            .awaitSingle()
    }
}