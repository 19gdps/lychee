package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.SongsManager
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureApiSongs(applicationData: ApplicationData) {
    routing {
        get("/v2/songs") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)
            val query = call.queryParameters["query"]
            val reupload = call.queryParameters["reupload"].toBoolean()

            call.respond(SuccessResponse(
                SongsManager.listSongs(
                    query, count, page, reupload,
                    applicationData
                )
            ))
        }
    }
}