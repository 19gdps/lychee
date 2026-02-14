package dev.xyze.lychee.api.routes

import dev.xyze.lychee.api.models.*
import dev.xyze.lychee.plugins.GJAccountPrincipal
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import dev.xyze.lychee.services.AccountsService
import dev.xyze.lychee.services.AuthService
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import kotlinx.serialization.json.*
import io.ktor.server.plugins.origin
import kotlinx.serialization.Serializable
import java.net.InetAddress

@Serializable
class LoginResponseData(val authkey: String)

@Serializable
class LoginRequestData(val username: String, val password: String)

@Serializable
class MeResponseData(val accountId: Int, val userId: Int?, val username: String) {

}
fun Application.configureApiAccounts(accountsService: AccountsService, authService: AuthService) {
    routing {
        post("/api/logout") {
            // authkey={}&mode={single|all}
            // {success: false, error: String}
            // {success: true, message: String}
            val params = call.receiveParameters()
            val token = params["authkey"]
            val mode = params["mode"].takeIf {
                it == "single" || it == "all"
            }

            if (token.isNullOrBlank() || mode == null) {
                call.respond(buildJsonObject {
                    put("success", false)
                    put("error", "Invalid parameters")
                })
                return@post
            }

            if (mode == "single") {
                authService.clearToken(token)
            } else {
                val result = authService.checkToken(token)
                if (result != null) {
                    authService.clearAllTokens(result.accountId)
                }
            }

            call.respond(buildJsonObject {
                put("success", true)
                put("message", "Successfully logged out!")
            })
        }
        post("/api/login") {
            // username={}&password={}
            // {success: false, error: String}
            // {success: true, message: String, authkey: String}
            val params = call.receiveParameters()
            val username = params["username"]
            val password = params["password"]

            if (username.isNullOrBlank() || password.isNullOrBlank()) {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Invalid parameters")
                })
                return@post
            }

            val (accountId, _) = authService.checkLogin(username, password) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Incorrect credentials")
                })
                return@post
            }

            val clientIp = call.request.origin.remoteAddress
            val token = authService.createToken(accountId, clientIp)
            call.respond(buildJsonObject {
                    put("success", true)
                    put("message", "Successfully logged in!")
                    put("authkey", token)
            })
        }
        post("/api/session") {
            // authkey={}
            val params = call.receiveParameters()
            val token = params["authkey"] ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Invalid parameters")
                })
                return@post
            }

            val result = authService.checkToken(token) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Invalid token")
                })
                return@post
            }

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            authService.createSession(result.accountId, clientIp)

            call.respond(buildJsonObject {
                    put("success", true)
                    put("message", "Session created!")
            })
        }
        post("/v2/account/login") {
            val params = call.receive<LoginRequestData>()

            val (accountId, _) = authService.checkLogin(params.username, params.password) ?:
                return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

            val clientIp = call.request.origin.remoteAddress
            val token = authService.createToken(accountId, clientIp)
            call.respond(SuccessResponse(LoginResponseData(token)))
        }

        authenticate("api") {
            get("/v2/account/me") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val details = accountsService.getAccountDetails(account.accountId)!!

                call.respond(SuccessResponse(MeResponseData(details.accountId, details.userId, details.username)))
            }
        }
    }
}
