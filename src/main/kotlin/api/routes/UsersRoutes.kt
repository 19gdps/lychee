package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.LeaderboardRow
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.UsersManager
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureApiUsers(database: ApplicationData) {
    routing {
        get("/v2/users/top") {
            val type = call.request.queryParameters["type"] ?: "stars"
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)

            val users = when (type) {
                "creators" -> UsersManager.getTopUsers(true, null, count, database)
                    .map { LeaderboardRow.fromGJUser(it) }
                else -> UsersManager.getTopUsers(false, null, count, database)
                    .map { LeaderboardRow.fromGJUser(it) }
            }

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/top_recent") {
            val type = call.request.queryParameters["daily"].toBoolean()
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)

            val users = UsersManager.getTopWeek(null, count, type, database)

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/{id}") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val user = LeaderboardRow.fromGJUser(UsersManager.getUserInfo(userId, database))

            call.respond(SuccessResponse(user))
        }
    }
}