package dev.xyze.lychee.api.routes

import dev.xyze.lychee.api.models.ApiInvalidCredentialsError
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.services.LevelsService
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun Application.configureApiLevels(levelsService: LevelsService) {
    routing {
        authenticate("api") {
            get("/v2/level/{id}/revisions") {
                val levelId = call.parameters["id"]?.toIntOrNull()
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions == 0) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(levelsService.getLevelRevisions(levelId)))
            }
        }
    }
}