package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.CommentsManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import java.net.InetAddress

@Serializable
data class CommentBulkDeleteBody(
    val comments: List<Long>,
    val type: String? = "delete",
)

fun Application.configureApiComments(applicationData: ApplicationData) {
    routing {
        authenticate("api", optional = true) {
            get("/v2/comments") {
                val page = call.queryParameters["page"]?.toIntOrNull() ?: 0
                val count = (call.queryParameters["count"]?.toIntOrNull() ?: 50).coerceIn(1, 100)
                val levels = call.queryParameters.getAll("level")?.mapNotNull { it.toIntOrNull() }
                val users = call.queryParameters.getAll("user")?.mapNotNull { it.toIntOrNull() }
                val excludeUsers = call.queryParameters.getAll("exclude_user")?.mapNotNull { it.toIntOrNull() }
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
                            excludeUsers = excludeUsers ?: emptyList(),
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

        authenticate("api") {
            post("/v2/comments/bulk-manage") {
                val params = call.receive<CommentBulkDeleteBody>()

                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 1) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val clientIp =  InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertBulkCommentManage(ActionsManager.ActionsUserIdentifier(
                    accountId = account.accountId,
                    ip = clientIp
                ), params.comments, params.type ?: "delete", application = applicationData)

                when (params.type) {
                    "unhide" -> CommentsManager.hideInList(params.comments, true, applicationData)
                    "hide" -> CommentsManager.hideInList(params.comments, true, applicationData)
                    else -> CommentsManager.deleteInList(params.comments, applicationData)
                }

                call.respond(HttpStatusCode.NoContent)
            }
            delete("/v2/comments/{id}") {
                val commentId = call.parameters["id"]?.toLongOrNull()
                    ?: return@delete call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 1) {
                    return@delete call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val clientIp =  InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertCommentDelete(ActionsManager.ActionsUserIdentifier(
                    accountId = account.accountId,
                    ip = clientIp
                ), commentId, application = applicationData)
                CommentsManager.deleteComment(commentId, applicationData)
            }
        }
    }
}