package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.*
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.AccountsManager.RegistrationResult
import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.utils.WordFilter
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import kotlinx.serialization.json.*
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.InetAddress
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class LoginResponseData(val authkey: String)

@Serializable
data class LoginRequestData(val username: String, val password: String)

@Serializable
data class RegisterRequestData(val username: String, val password: String, val email: String)

@Serializable
data class MeResponseData(val accountId: Int, val userId: Int?, val username: String)

@Serializable
@SerialName("invalid_registration")
data class ApiInvalidRegistrationError(val errorCode: RegistrationResult) : ApiError()

@Serializable
data class CreateLegacyTokenBody(val password: String)

@Serializable
data class CreateLegacyTokenResponse(val token: String)

@OptIn(ExperimentalUuidApi::class)
fun Application.configureApiAccounts(applicationData: ApplicationData) {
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

            val clientIp = withContext(Dispatchers.IO) {
                InetAddress.getByName(call.request.origin.remoteAddress)
            }

            val accountData = AuthManager.checkLoginLimited(clientIp, username, password, applicationData)
            val accountId = when (accountData) {
                is AuthManager.AccountLoginResult.Success -> accountData.account.accountId
                is AuthManager.AccountLoginResult.Limited -> return@post call.respond(buildJsonObject {
                    put("success", false)
                    put("error", "Too many recent login attempts")
                })
                else -> return@post call.respond(buildJsonObject {
                    put("success", false)
                    put("error", "Incorrect credentials")
                })
            }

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

            val clientIp = withContext(Dispatchers.IO) {
                InetAddress.getByName(call.request.origin.remoteAddress)
            }

            val accountData = AuthManager.checkLoginLimited(clientIp, params.username, params.password, applicationData)
            val accountId = when (accountData) {
                is AuthManager.AccountLoginResult.Success -> accountData.account.accountId
                is AuthManager.AccountLoginResult.Limited -> return@post call.respond(FailureResponse(ApiRatelimitedError()))
                else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
            }

            val token = AuthManager.createToken(accountId, clientIp, applicationData)
            call.respond(SuccessResponse(LoginResponseData(token)))
        }

        post("/v2/account/register") {
            val params = call.receive<RegisterRequestData>()

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            if (AccountsManager.checkAccountLimit(clientIp, applicationData) > 1) {
                call.respond(FailureResponse(ApiRatelimitedError()))
                return@post
            }

            val filteredUsername = WordFilter.filter(params.username)

            val detailsCheck = AccountsManager.checkAccountDetails(filteredUsername, params.password, params.email, applicationData)
            if (detailsCheck != RegistrationResult.SUCCESS) {
                call.respond(FailureResponse(ApiInvalidRegistrationError(detailsCheck)))
                return@post
            }

            // promote the first account created to the highest permissions level
            AccountsManager.registerAccount(filteredUsername, params.password, params.email, clientIp, applicationData)
            call.respond(HttpStatusCode.Created)
        }

        authenticate("api") {
            post("/v2/account/session") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                AuthManager.createSession(account.accountId, clientIp, applicationData)

                call.respond(HttpStatusCode.Created)
            }
            post("/v2/account/create-legacy-token") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val params = call.receive<CreateLegacyTokenBody>()

                val username = AccountsManager.getAccountDetails(account.accountId, applicationData)?.username!!

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

                when (AuthManager.checkLoginLimited(clientIp, username, params.password, applicationData)) {
                    is AuthManager.AccountLoginResult.Success -> {}
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(FailureResponse(ApiRatelimitedError()))
                    else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }

                val token = AuthManager.assignGJP2Token(account.accountId, applicationData)

                call.respond(SuccessResponse(CreateLegacyTokenResponse(token)))
            }

            get("/v2/account/devices") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                call.respond(SuccessResponse(AuthManager.getDevices(account.accountId, applicationData)))
            }

            delete("/v2/account/devices/{token}") {
                val token = Uuid.parseOrNull(call.parameters["token"] ?: "")
                    ?: return@delete call.respond(FailureResponse(ApiInvalidRequestError()))

                AuthManager.clearDevice(token, applicationData)

                call.respond(HttpStatusCode.NoContent)
            }

            post("/v2/account/logout") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val allDevices = call.queryParameters["all"].toBoolean()

                if (!allDevices) {
                    AuthManager.clearDevice(account.device, applicationData)
                } else {
                    AuthManager.clearAllTokens(account.accountId, applicationData)
                }

                call.respond(HttpStatusCode.NoContent)
            }

            get("/v2/account/me") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val details = AccountsManager.getAccountDetails(account.accountId, applicationData)!!

                call.respond(SuccessResponse(MeResponseData(details.accountId, details.userId, details.username)))
            }
        }
    }
}
