package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.gd.models.GJComment
import dev.xyze.lychee.utils.commands.CommandUserInfo
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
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

object CommentsManager {
    data class CommentsResponse(
        val comments: List<GJComment>,
        val users: List<Triple<Int, String, Int>>,
        val count: Int,
    )

    suspend fun getComments(levelId: Int, page: Int, application: ApplicationData): CommentsResponse {
        if (!LevelsManager.checkLevelExists(levelId, application)) {
            return CommentsResponse(
                comments = emptyList(),
                users = emptyList(),
                count = 0
            )
        }

        val count = application.dsl.selectCount().from(Comments.COMMENTS)
            .where(Comments.COMMENTS.LEVEL_ID.eq(levelId))
            .and(Comments.COMMENTS.HIDDEN.eq(false))
            .awaitFirst().value1()

        if (count == 0) {
            return CommentsResponse(
                comments = emptyList(),
                users = emptyList(),
                count = 0
            )
        }

        val records = application.dsl.select(
                Comments.COMMENTS.BODY,
                Comments.COMMENTS.AUTHOR_ID,
                Comments.COMMENTS.LIKES,
                Comments.COMMENTS.COMMENT_ID,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.NAME
            )
            .from(
                Comments.COMMENTS
                .leftOuterJoin(Users.USERS)
                .on(Users.USERS.USER_ID.eq(Comments.COMMENTS.AUTHOR_ID))
                .leftOuterJoin(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.USER_ID.eq(Comments.COMMENTS.AUTHOR_ID))
            )
            .where(Comments.COMMENTS.LEVEL_ID.eq(levelId))
            .and(Comments.COMMENTS.HIDDEN.eq(false))
            .orderBy(Comments.COMMENTS.TIMESTAMP.desc())
            .limit(10)
            .offset(page * 10)

        val comments = mutableListOf<GJComment>()
        val users = mutableMapOf<Int, Triple<Int, String, Int>>()

        for (record in records) {
            val comment = GJComment(
                levelId = levelId,
                comment = record.getValue(Comments.COMMENTS.BODY)!!,
                authorId = record.getValue(Comments.COMMENTS.AUTHOR_ID)!!,
                likes = record.getValue(Comments.COMMENTS.LIKES)!!,
                id = record.getValue(Comments.COMMENTS.COMMENT_ID)!!.toInt(),
                hidden = false,
                authorAccountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID) ?: 0
            )

            comments.add(comment)

            if (!users.contains(comment.authorId)) {
                val accountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID) ?: 0
                val userName = record.getValue(Users.USERS.NAME)!!

                users[comment.authorId] = Triple(comment.authorId, userName, accountId)
            }
        }

        return CommentsResponse(comments, users.values.toList(), count)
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

    suspend fun deleteComment(levelId: Int, commentId: Long, application: ApplicationData) {
        application.dsl.deleteFrom(Comments.COMMENTS)
            .where(Comments.COMMENTS.COMMENT_ID.eq(commentId))
            .and(Comments.COMMENTS.LEVEL_ID.eq(levelId))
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
}