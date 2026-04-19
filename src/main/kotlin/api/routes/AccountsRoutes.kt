package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.*
import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import dev.xyze.lychee.services.AccountsService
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
fun Application.configureApiAccounts(accountsService: AccountsService, applicationData: ApplicationData) {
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
                AuthManager.clearToken(token, applicationData)
            } else {
                val result = AuthManager.checkToken(token, applicationData)
                if (result != null) {
                    AuthManager.clearAllTokens(result.accountId, applicationData)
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

            val (accountId, _) = AuthManager.checkLogin(username, password, applicationData) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Incorrect credentials")
                })
                return@post
            }

            val clientIp = call.request.origin.remoteAddress
            val token = AuthManager.createToken(accountId, clientIp, applicationData)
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

            val result = AuthManager.checkToken(token, applicationData) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Invalid token")
                })
                return@post
            }

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            AuthManager.createSession(result.accountId, clientIp, applicationData)

            call.respond(buildJsonObject {
                    put("success", true)
                    put("message", "Session created!")
            })
        }
        post("/v2/account/login") {
            val params = call.receive<LoginRequestData>()

            val (accountId, _) = AuthManager.checkLogin(params.username, params.password, applicationData) ?:
                return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

            val clientIp = call.request.origin.remoteAddress
            val token = AuthManager.createToken(accountId, clientIp, applicationData)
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
