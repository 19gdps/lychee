package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.lychee.enums.ActionTypes
import org.jooq.lychee.tables.Actions
import org.jooq.lychee.tables.Tasks
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.time.OffsetDateTime
import java.util.UUID

class ActionsService(val database: DatabaseManager) {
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

    suspend fun insertCommentDelete(user: ActionsUserIdentifier, commentId: Long) {
        val inet = Inet.inet(user.ip)
        database.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.COMMENT_DELETE, commentId.toInt(),
        ).awaitSingle()
    }

    suspend fun insertLevelDelete(user: ActionsUserIdentifier, levelId: Int) {
        val inet = Inet.inet(user.ip)
        database.dsl.insertInto(Actions.ACTIONS,
            Actions.ACTIONS.BY_ACCOUNT, Actions.ACTIONS.BY_USER, Actions.ACTIONS.IP,
            Actions.ACTIONS.TYPE, Actions.ACTIONS.ON_ID
        ).values(
            user.accountId, user.userId, inet,
            ActionTypes.LEVEL_DELETE, levelId,
        ).awaitSingle()
    }

    suspend fun updateTaskTime(name: String) {
        val now = OffsetDateTime.now()
        database.dsl.insertInto(Tasks.TASKS,
            Tasks.TASKS.NAME, Tasks.TASKS.LAST_EXECUTED)
            .values(name, now)
            .onConflict()
            .doUpdate()
            .set(Tasks.TASKS.LAST_EXECUTED, now)
            .awaitSingle()
    }
}