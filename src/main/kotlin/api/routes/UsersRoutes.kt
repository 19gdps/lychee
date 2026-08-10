package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidCredentialsError
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.BanUserBody
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.utils.webhook.RateWebhookActionBy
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.enums.BanTypes
import java.net.InetAddress

context(_: ApplicationData)
fun Application.configureApiUsers() {
    routing {
        get("/v2/users") {
            val query = call.request.queryParameters["query"] ?: ""
            val page = call.request.queryParameters["page"]?.toIntOrNull() ?: 0

            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)

            val users = UsersManager.searchUsers(query, page, count)
            call.respond(SuccessResponse(users))
        }
        get("/v2/users/top") {
            val type = call.request.queryParameters["type"] ?: "stars"
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)
            val maxVersion = call.request.queryParameters["max_version"]?.toIntOrNull() ?: 19

            val typeEnum = UsersManager.TopStatType.entries.find {
                it.name.equals(type, true)
            } ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val users = UsersManager.getTopUsers(typeEnum, null, maxVersion, count)

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/top-recent") {
            val period = call.request.queryParameters["daily"].toBoolean()
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 250).coerceIn(1, 500)
            val maxVersion = call.request.queryParameters["max_version"]?.toIntOrNull() ?: 19

            val type = call.request.queryParameters["type"] ?: "stars"
            val typeEnum = UsersManager.TopStatType.entries.find {
                it.name.equals(type, true)
            } ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val users = UsersManager.getTopWeek(typeEnum, null, count, period, maxVersion)

            call.respond(SuccessResponse(users))
        }
        get("/v2/users/{id}") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val user = UsersManager.getUserInfo(userId, 19, true)
                ?: return@get call.respond(HttpStatusCode.NotFound)

            call.respond(SuccessResponse(user))
        }
        get("/v2/users/{id}/history") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val data = UsersManager.getUserGains(userId)
            call.respond(SuccessResponse(data))
        }
        get("/v2/users/{id}/relative") {
            val userId = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))
            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 50).coerceIn(1, 100)

            val type = call.request.queryParameters["type"] ?: "stars"
            val typeEnum = UsersManager.TopStatType.entries.find {
                it.name.equals(type, true)
            } ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

            val data = UsersManager.getRelativeUser(typeEnum, userId, null, 19, count)
            call.respond(SuccessResponse(data))
        }
        authenticate("api") {
            get("/v2/users/{id}/bans") {
                val userId = call.parameters["id"]?.toIntOrNull()
                    ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions == 0) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(UsersManager.getUserBans(userId)))
            }
            post("/v2/users/{id}/bans") {
                val userId = call.parameters["id"]?.toIntOrNull()
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions == 0) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val body = call.receive<BanUserBody>()
                val type = BanTypes.entries.find {
                    it.literal.equals(body.type, true)
                } ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                if (UsersManager.hasBan(userId, type)) {
                    return@post call.respond(HttpStatusCode.Created)
                }

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                val details = AccountsManager.getAccountDetails(account.accountId)

                UsersManager.createBan(userId, type, body.reason)

                ActionsManager.insertUserBan(ActionsManager.ActionsUserIdentifier(
                    accountId = account.accountId,
                    userId = details?.userId,
                    ip = clientIp
                ), userId, type.literal)

                val reasonText = body.reason ?: "_(none provided)_"
                ActionsManager.postGenericWebhook(
                    ActionsManager.WebhookType.MOD_ACTIONS,
                    title = "Action - Ban",
                    details = "User $userId was given a ${type.literal} ban with reason \"$reasonText\".",
                    actionBy = RateWebhookActionBy(
                        id = account.accountId,
                        name = details?.username ?: "Unknown"
                    ),
                )

                call.respond(HttpStatusCode.Created)
            }
            delete("/v2/users/{id}/bans/{type}") {
                val userId = call.parameters["id"]?.toIntOrNull()
                    ?: return@delete call.respond(FailureResponse(ApiInvalidRequestError()))

                val typeParam = call.parameters["type"]
                val type = BanTypes.entries.find {
                    it.literal.equals(typeParam, true)
                } ?: return@delete call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@delete call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions == 0) {
                    return@delete call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val clientIp = withContext(Dispatchers.IO) {
                    InetAddress.getByName(call.request.origin.remoteAddress)
                }

                val details = AccountsManager.getAccountDetails(account.accountId)

                UsersManager.deleteBan(userId, type)

                ActionsManager.insertUserBanRemoval(ActionsManager.ActionsUserIdentifier(
                    accountId = account.accountId,
                    userId = details?.userId,
                    ip = clientIp
                ), userId, type.literal)

                ActionsManager.postGenericWebhook(
                    ActionsManager.WebhookType.MOD_ACTIONS,
                    title = "Action - Unban",
                    details = "User $userId was given a ${type.literal} unban.",
                    actionBy = RateWebhookActionBy(
                        id = account.accountId,
                        name = details?.username ?: "Unknown"
                    ),
                )

                call.respond(HttpStatusCode.NoContent)
            }
            post("/v2/users/{id}/recalculate-points") {
                val userId = call.parameters["id"]?.toIntOrNull()
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 2) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                LevelPointsManager.recalculateUserPoints(userId)

                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}