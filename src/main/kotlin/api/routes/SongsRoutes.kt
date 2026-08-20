package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidCredentialsError
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiReuploadFailedError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.ReuploadErrorCode
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.SongsManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import io.ktor.http.HttpStatusCode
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
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import java.net.InetAddress

@Serializable
data class EditSongData(
    val name: String? = null,
    val author: String? = null,
    val download: String? = null
)

@Serializable
data class ReuploadSongData(
    val url: String,
    val nameOverride: String? = null,
    val authorOverride: String? = null
)

context(_: ApplicationData)
fun Application.configureApiSongs() {
    routing {
        get("/v2/songs") {
            val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
            val count = (call.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)
            val query = call.queryParameters["query"]
            val reupload = call.queryParameters["reupload"].toBoolean()

            call.respond(SuccessResponse(
                SongsManager.listSongs(
                    query, count, page, reupload,
                )
            ))
        }
        get("/v2/songs/{id}") {
            val id = call.parameters["id"]?.toIntOrNull() ?: 0
            val song = SongsManager.getSong(id, withFallback = false)
                ?: return@get call.respond(HttpStatusCode.NotFound)

            call.respond(SuccessResponse(song))
        }

        authenticate("api") {
            rateLimit(RateLimitName("fetch")) {
                post("/v2/songs/reupload") {
                    val account = call.principal<GJAccountPrincipal>()
                        ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                    val params = call.receive<ReuploadSongData>()

                    val songId = SongsManager.reuploadSong(params.url, params.nameOverride, params.authorOverride)

                    if (songId > 0) {
                        val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                        ActionsManager.insertSongReupload(
                            ActionsManager.ActionsUserIdentifier(
                                accountId = account.accountId,
                                ip = clientIp
                            ), songId, params.url,
                        )

                        call.respond(SuccessResponse(songId))
                    } else {
                        val errorCode = when (songId) {
                            -4 -> ReuploadErrorCode.FETCH_FAILED
                            -3 -> ReuploadErrorCode.REUPLOAD_EXISTS
                            -2 -> ReuploadErrorCode.INVALID_DATA
                            else -> ReuploadErrorCode.GENERIC
                        }

                        call.respond(FailureResponse(ApiReuploadFailedError(errorCode)))
                    }
                }
            }

            patch("/v2/songs/{id}") {
                val params = call.receive<EditSongData>()

                val songId = call.parameters["id"]?.toIntOrNull()
                    ?: return@patch call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@patch call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 1) {
                    return@patch call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val (title, author, download) = SongsManager.editSong(songId, params.name, params.author, params.download)
                val originalData = ActionsManager.SongEditData(
                    title, author, download
                )
                val newData = ActionsManager.SongEditData(
                    params.name, params.author, params.download
                )

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertSongEdit(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        ip = clientIp
                    ), songId, originalData, newData,
                )

                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}