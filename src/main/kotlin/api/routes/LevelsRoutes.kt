package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidCredentialsError
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiRatelimitedError
import dev.xyze.lychee.api.models.ApiReuploadFailedError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.ReuploadErrorCode
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.LevelActionsManager
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.managers.LevelsManager
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.parseUrl
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.query
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import java.net.InetAddress
import kotlin.uuid.Uuid

@Serializable
data class CreateMapPackBody(
    val name: String,
    val levels: List<Int>,
    val stars: Int,
    val coins: Int,
    val difficulty: Int,
    val textColor: Int,
    val barColor: Int
)

@Serializable
data class ReuploadLevelData(val baseUrl: String, val levelId: Int)

context(_: ApplicationData)
fun Application.configureApiLevels() {
    routing {
        authenticate("api") {
            get("/v2/levels/{id}/revisions") {
                val levelId = call.parameters["id"]?.toIntOrNull()
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 2) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(LevelsManager.getLevelRevisions(levelId)))
            }
            get("/v2/levels/{id}/revisions/{revision}") {
                val revisionString = call.parameters["revision"]
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val revisionId = Uuid.parseOrNull(revisionString)
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 2) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(LevelsManager.getLevelRevision(revisionId)))
            }
            post("/v2/levels/{id}/revisions/{revision}/restore") {
                val revisionString = call.parameters["revision"]
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val revisionId = Uuid.parseOrNull(revisionString)
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 2) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                LevelsManager.restoreRevision(revisionId)

                call.respond(HttpStatusCode.NoContent)
            }
            post("/v2/levels/{id}/restore") {
                val levelId = call.parameters["id"]?.toIntOrNull()
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 2) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                LevelsManager.removeLevelDeletion(levelId)

                call.respond(HttpStatusCode.NoContent)
            }

            rateLimit(RateLimitName("fetch")) {
                post("/v2/levels/reupload") {
                    val account = call.principal<GJAccountPrincipal>()
                        ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                    val params = call.receive<ReuploadLevelData>()

                    val baseUrl = parseUrl(params.baseUrl)
                        ?: return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.INVALID_DATA)))

                    if (baseUrl.protocol != URLProtocol.HTTP && baseUrl.protocol != URLProtocol.HTTPS) {
                        return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.INVALID_DATA)))
                    }

                    // somewhat reasonable "pre-2.0" check, even if people are uploading 1.9 levels still (sob)
                    // https://history.geometrydash.eu/api/v1/search/level/advanced/?filter=cache_game_version%3C=19&sort=online_id:desc
                    if (baseUrl.host == "www.boomlings.com" && params.levelId >= 12_000_000) {
                        return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.LEVEL_TOO_RECENT)))
                    }

                    val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                    val userIdentifier = ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        ip = clientIp
                    )

                    if (ActionsManager.checkLevelReuploadLimit(userIdentifier) >= 5) {
                        return@post call.respond(FailureResponse(ApiRatelimitedError()))
                    }

                    if (ActionsManager.checkLevelReuploaded(params.levelId, baseUrl.host)) {
                        return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.REUPLOAD_EXISTS)))
                    }

                    val levelId = LevelsManager.reuploadLevel(baseUrl, params.levelId, clientIp)
                        ?: return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.FETCH_FAILED)))

                    if (levelId == -1) {
                        return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.LEVEL_TOO_RECENT)))
                    } else if (levelId == -2) {
                        return@post call.respond(FailureResponse(ApiReuploadFailedError(ReuploadErrorCode.INVALID_DATA)))
                    }

                    ActionsManager.insertLevelReupload(
                        userIdentifier,
                        levelId,
                        params.levelId,
                        baseUrl.host
                    )

                    call.respond(SuccessResponse(levelId))
                }
            }
        }
        get("/v2/levels/shared-points") {
            call.respond(SuccessResponse(LevelPointsManager.getSharedPoints()))
        }
        get("/v2/levels/sends") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 50).coerceIn(1, 100)

            call.respond(SuccessResponse(LevelActionsManager.getSends(page, count)))
        }
        get("/v2/levels/most-reported") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 50).coerceIn(1, 100)

            call.respond(SuccessResponse(LevelActionsManager.getMostReported(page, count)))
        }
        authenticate("api", optional = true) {
            get("/v2/levels/{id}") {
                val levelId = call.parameters["id"]?.toIntOrNull()
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val download = call.queryParameters["with_data"].toBoolean()

                val account = call.principal<GJAccountPrincipal>()
                val withRecord = download && (account?.permissions ?: 0) >= 1

                val level = LevelsManager.downloadLevel(levelId, download, withRecord)
                    ?: return@get call.respond(HttpStatusCode.NotFound)

                call.respond(SuccessResponse(level))
            }
            get("/v2/levels") {
                val account = call.principal<GJAccountPrincipal>()
                val userId = if (account != null)
                        AccountsManager.userForAccount(account.accountId)
                    else null

                val type = LevelsManager.SearchLevelType.fromString(call.queryParameters["type"] ?: "search_string")
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))
                val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
                val query = call.queryParameters["query"] ?: ""
                val noPoints = call.queryParameters["no_points"].toBoolean()
                val epic = call.queryParameters["epic"].toBoolean()
                val count = (call.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 100)

                val star = call.queryParameters["star"].toBoolean()
                val unrated = call.queryParameters["no_stars"].toBoolean()
                val twoPlayer = call.queryParameters["two_player"].toBoolean()
                val original = call.request.queryParameters["original"].toBoolean()
                val featured = call.request.queryParameters["featured"].toBoolean()
                val noReupload = call.request.queryParameters["no_reupload"].toBoolean()

                val audioTrack = call.request.queryParameters["audio_track"]?.toIntOrNull()
                val customSong = call.request.queryParameters["custom_song"].toBoolean()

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
                        featured = featured,
                        epic = epic,
                        original = original,
                        twoPlayer = twoPlayer,
                        gameVersion = 19,
                        noStar = unrated,
                        star = star,
                        audioTrack = audioTrack,
                        customSong = customSong,
                        completedLevels = null,
                        noCreatorPoints = noPoints,
                        currentUser = userId,
                        noReupload = noReupload,
                        count = count,
                    ),
                )

                call.respond(SuccessResponse(levels))
            }
            query("/v2/levels") {
                val account = call.principal<GJAccountPrincipal>()
                val userId = if (account != null)
                    AccountsManager.userForAccount(account.accountId)
                else null

                val params = call.receive<LevelsManager.AdvancedSearchLevelData>()
                val levels = LevelsManager.searchLevelsAdvanced(
                    params.copy(unlistedBypassUser = userId, total = params.total.coerceIn(0, 100)),
                )
                call.respond(SuccessResponse(levels))
            }
        }
        get("/v2/packs") {
            call.respond(SuccessResponse(LevelsManager.getAllMapPacks()))
        }
        authenticate("api") {
            post("/v2/packs") {
                val params = call.receive<CreateMapPackBody>()
                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 1) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val packId = LevelsManager.createMapPack(
                    params.name, params.levels, params.stars,
                    params.coins, params.difficulty, params.textColor,
                    params.barColor
                )

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertPackCreate(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        ip = clientIp
                    ), packId,
                )

                call.respond(HttpStatusCode.Created)
            }
            patch("/v2/packs/{id}") {
                val packId = call.parameters["id"]?.toIntOrNull()
                    ?: return@patch call.respond(FailureResponse(ApiInvalidRequestError()))

                val params = call.receive<ActionsManager.MapPackEditData>()
                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 1) {
                    return@patch call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val original = LevelsManager.editMapPack(packId, params)

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertPackEdit(ActionsManager.ActionsUserIdentifier(
                    accountId = account.accountId,
                    ip = clientIp
                ), packId, original, params)

                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}