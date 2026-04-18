package dev.xyze.lychee.api.routes

import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.LeaderboardRow
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.services.UsersService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureApiUsers(usersService: UsersService) {
    routing {
        get("/v2/users") {
            val type = call.request.queryParameters["type"] ?: "stars"
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)

            val users = when (type) {
                "creators" -> usersService.getTopUsers(true, null, count)
                    .map { LeaderboardRow.fromGJUser(it) }
                else -> usersService.getTopUsers(false, null, count)
                    .map { LeaderboardRow.fromGJUser(it) }
            }

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/top_recent") {
            val type = call.request.queryParameters["daily"].toBoolean()
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)

            val users = usersService.getTopWeek(null, count, type)

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/{id}") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val user = LeaderboardRow.fromGJUser(usersService.getUserInfo(userId)
                ?: return@get call.respond(HttpStatusCode.NotFound))

            call.respond(SuccessResponse(user))
        }
    }
}