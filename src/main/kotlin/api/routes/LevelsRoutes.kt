package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidCredentialsError
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.LevelActionsManager
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.managers.LevelsManager
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.application
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.launch

fun Application.configureApiLevels(applicationData: ApplicationData) {
    routing {
        authenticate("api") {
            get("/v2/levels/{id}/revisions") {
                val levelId = call.parameters["id"]?.toIntOrNull()
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions == 0) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(LevelsManager.getLevelRevisions(levelId, applicationData)))
            }
        }
        get("/v2/levels/shared-points") {
            call.respond(SuccessResponse(LevelPointsManager.getSharedPoints(applicationData)))
        }
        get("/v2/levels/sends") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)

            call.respond(SuccessResponse(LevelActionsManager.getSends(page, count, applicationData)))
        }
        get("/v2/levels/most-reported") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)

            call.respond(SuccessResponse(LevelActionsManager.getMostReported(page, count, applicationData)))
        }
        authenticate("api", optional = true) {
            get("/v2/levels") {
                val account = call.principal<GJAccountPrincipal>()
                val userId = if (account != null)
                        AccountsManager.userForAccount(account.accountId, applicationData)
                    else null

                val type = LevelsManager.SearchLevelType.fromString(call.queryParameters["type"] ?: "search_string")
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))
                val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
                val query = call.queryParameters["query"] ?: ""
                val noPoints = call.queryParameters["no_points"].toBoolean()
                val epic = call.queryParameters["epic"].toBoolean()
                val count = (call.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)

                val diffs = call.queryParameters.getAll("diff")?.mapNotNull { it.toIntOrNull() }
                val lens = call.queryParameters.getAll("length")?.mapNotNull { it.toIntOrNull() }

                val levels = LevelsManager.searchLevels(
                    LevelsManager.SearchLevelData(
                        query = query,
                        type = type,
                        diff = diffs,
                        len = lens,
                        page = page,
                        total = 10,
                        uncompleted = false,
                        featured = false,
                        epic = epic,
                        original = false,
                        twoPlayer = false,
                        gameVersion = 19,
                        noStar = false,
                        star = false,
                        audioTrack = null,
                        customSong = false,
                        completedLevels = null,
                        noCreatorPoints = noPoints,
                        currentUser = userId,
                        count = count,
                    ),
                    applicationData
                )

                call.respond(SuccessResponse(levels))
            }
        }
        get("/v2/packs") {
            call.respond(SuccessResponse(LevelsManager.getAllMapPacks(applicationData)))
        }
        authenticate("cron") {
            post("/v2/cron/delete-old-levels") {
                application.launch {
                    LevelsManager.clearOldDeletedLevels(applicationData)
                }

                call.respond(HttpStatusCode.Accepted)
            }
        }
    }
}