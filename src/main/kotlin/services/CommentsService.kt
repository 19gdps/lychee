package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import dev.xyze.lychee.gd.models.GJComment
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.impl.DSL.exists
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Bans
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress

class CommentsService(val database: DatabaseManager) {
    data class CommentsResponse(
        val comments: List<GJComment>,
        val users: List<Triple<Int, String, Int>>,
        val count: Int,
    )

    suspend fun getComments(levelId: Int, page: Int): CommentsResponse {
        val levelExists = database.dsl.select(exists(
            database.dsl.selectOne().from(Levels.LEVELS)
                .where(Levels.LEVELS.LEVEL_ID.eq(levelId)
                    .and(Levels.LEVELS.SOFT_DELETED.isNull))
        )).awaitSingle().value1()
        if (!levelExists) {
            return CommentsResponse(
                comments = emptyList(),
                users = emptyList(),
                count = 0
            )
        }

        val count = database.dsl.selectCount().from(Comments.COMMENTS)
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

        val records = database.dsl.select(
                Comments.COMMENTS.BODY,
                Comments.COMMENTS.AUTHOR_ID,
                Comments.COMMENTS.LIKES,
                Comments.COMMENTS.COMMENT_ID,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Users.USERS.NAME
            )
            .from(Comments.COMMENTS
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

    suspend fun uploadComment(levelId: Int, authorId: Int, comment: String, ip: InetAddress): Long {
        val inet = Inet.inet(ip)

        val isBanned = database.dsl.select(exists(
            database.dsl.selectOne().from(Bans.BANS)
                .where(Bans.BANS.USER_ID.eq(authorId)
                    .and(Bans.BANS.TYPE.eq(BanTypes.COMMENT)))
        )).awaitSingle().value1()
        if (isBanned) {
            return -10
        }

        val levelExists = database.dsl.select(exists(
            database.dsl.selectOne().from(Levels.LEVELS)
                .where(Levels.LEVELS.LEVEL_ID.eq(levelId)
                    .and(Levels.LEVELS.SOFT_DELETED.isNull))
        )).awaitSingle().value1()
        if (!levelExists) {
            return -1
        }

        return database.dsl.insertInto(Comments.COMMENTS,
            Comments.COMMENTS.LEVEL_ID, Comments.COMMENTS.AUTHOR_ID,
            Comments.COMMENTS.BODY, Comments.COMMENTS.IP
        )
            .values(levelId, authorId, comment, inet)
            .returning(Comments.COMMENTS.COMMENT_ID)
            .awaitSingle().commentId ?: -1
    }
}
