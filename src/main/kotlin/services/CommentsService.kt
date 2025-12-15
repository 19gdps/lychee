package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import dev.xyze.lychee.gd.models.GJComment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Users

class CommentsService(val database: DatabaseManager) {
    data class CommentsResponse(
        val comments: List<GJComment>,
        val users: List<Triple<Int, String, Int?>>,
        val count: Int,
    )

    suspend fun getComments(levelId: Int, page: Int): CommentsResponse {
        val count = withContext(Dispatchers.IO) {
            database.dsl.selectCount().from(Comments.COMMENTS)
                .where(Comments.COMMENTS.COMMENT_LEVEL_ID.eq(levelId))
                .and(Comments.COMMENTS.COMMENT_HIDDEN.eq(false))
                .fetchOne(0, Int::class.java)
        } ?: 0

        if (count == 0) {
            return CommentsResponse(
                comments = emptyList(),
                users = emptyList(),
                count = 0
            )
        }

        val records = withContext(Dispatchers.IO) {
            database.dsl.select(
                Comments.COMMENTS.COMMENT_BODY,
                Comments.COMMENTS.COMMENT_AUTHOR_ID,
                Comments.COMMENTS.COMMENT_LIKES,
                Comments.COMMENTS.COMMENT_ID,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.USER_NAME
            )
            .from(Comments.COMMENTS
                .leftOuterJoin(Users.USERS)
                .on(Users.USERS.USER_ID.eq(Comments.COMMENTS.COMMENT_AUTHOR_ID))
                .leftOuterJoin(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.ACCOUNT_USER_ID.eq(Comments.COMMENTS.COMMENT_AUTHOR_ID))
            )
            .where(Comments.COMMENTS.COMMENT_LEVEL_ID.eq(levelId))
            .and(Comments.COMMENTS.COMMENT_HIDDEN.eq(false))
            .orderBy(Comments.COMMENTS.COMMENT_TIMESTAMP.desc())
            .limit(10)
            .offset(page * 10)
            .fetch()
        }

        val comments = mutableListOf<GJComment>()
        val users = mutableMapOf<Int, Triple<Int, String, Int?>>()

        for (record in records) {
            val comment = GJComment(
                levelId = levelId,
                comment = record.getValue(Comments.COMMENTS.COMMENT_BODY)!!,
                authorId = record.getValue(Comments.COMMENTS.COMMENT_AUTHOR_ID)!!,
                likes = record.getValue(Comments.COMMENTS.COMMENT_LIKES)!!,
                id = record.getValue(Comments.COMMENTS.COMMENT_ID)!!.toInt(),
                hidden = false,
                authorAccountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID) ?: 0
            )

            comments.add(comment)

            if (!users.contains(comment.authorId)) {
                val accountId = record.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)
                val userName = record.getValue(Users.USERS.USER_NAME)!!

                users[comment.authorId] = Triple(comment.authorId, userName, accountId)
            }
        }

        return CommentsResponse(comments, users.values.toList(), count)
    }

    suspend fun uploadComment(levelId: Int, authorId: Int, comment: String) {
        withContext(Dispatchers.IO) {
            database.dsl.insertInto(Comments.COMMENTS,
                Comments.COMMENTS.COMMENT_LEVEL_ID, Comments.COMMENTS.COMMENT_AUTHOR_ID, Comments.COMMENTS.COMMENT_BODY
            )
            .values(levelId, authorId, comment)
            .execute()
        }
    }
}
