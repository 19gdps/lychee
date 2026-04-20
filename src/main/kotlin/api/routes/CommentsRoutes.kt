package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.CommentsManager
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureApiComments(applicationData: ApplicationData) {
    routing {
        get("/v2/comments") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)
            val levels = call.queryParameters.getAll("level")?.mapNotNull { it.toIntOrNull() }
            val users = call.queryParameters.getAll("user")?.mapNotNull { it.toIntOrNull() }
            val requires = call.queryParameters.getAll("include")
            val excludes = call.queryParameters.getAll("exclude")

            val sortValue = call.queryParameters["sort"]
            val sort = CommentsManager.CommentSearchSort.entries.find {
                it.name.equals(sortValue, true)
            } ?: CommentsManager.CommentSearchSort.TIMESTAMP
            val ascending = call.queryParameters["reverse"].toBoolean()

            call.respond(SuccessResponse(
                CommentsManager.advancedSearch(
                    CommentsManager.AdvancedSearchParams(
                        require = requires ?: emptyList(),
                        requireNot = excludes ?: emptyList(),
                        users = users ?: emptyList(),
                        levels = levels ?: emptyList(),
                        total = count,
                        page = page,
                        sort = sort,
                        ascending = ascending,
                    ),
                    applicationData
                )
            ))
        }
    }
}