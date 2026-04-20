package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.UsersManager
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureApiUsers(database: ApplicationData) {
    routing {
        get("/v2/users") {
            val query = call.request.queryParameters["query"] ?: ""
            val page = call.request.queryParameters["page"]?.toIntOrNull() ?: 0

            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)

            val users = UsersManager.searchUsers(query, page, count, database)
            call.respond(SuccessResponse(users))
        }
        get("/v2/users/top") {
            val type = call.request.queryParameters["type"] ?: "stars"
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)

            val users = when (type) {
                "creators" -> UsersManager.getTopUsers(true, null, count, database)
                else -> UsersManager.getTopUsers(false, null, count, database)
            }

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/top-recent") {
            val type = call.request.queryParameters["daily"].toBoolean()
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)

            val users = UsersManager.getTopWeek(null, count, type, database)

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/{id}") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val user = UsersManager.getUserInfo(userId, database)

            call.respond(SuccessResponse(user))
        }
        get("/v2/users/{id}/stat-history") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val data = UsersManager.getUserGains(userId, database)
            call.respond(SuccessResponse(data))
        }
    }
}