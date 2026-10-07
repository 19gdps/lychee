package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.*
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.AccountsManager.RegistrationResult
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.managers.EmailManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.utils.WordFilter
import dev.xyze.lychee.utils.webhook.RateWebhookActionBy
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import kotlinx.serialization.json.*
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.net.InetAddress
import kotlin.uuid.Uuid

@Serializable
data class LoginResponseData(val authkey: String)

@Serializable
data class LoginRequestData(val username: String, val password: String)

@Serializable
data class RegisterRequestData(val username: String, val password: String, val email: String, val challenge: String)

@Serializable
data class MeResponseData(val accountId: Int, val id: Int?, val name: String, val user: ApiUser?, val permissionLevel: Int)

@Serializable
data class ExtraAccountInfo(
    val devices: List<ApiDevice>,
    val hasLegacyToken: Boolean,
    val hasSession: Boolean,
    val email: String,
    val emailVerified: Boolean,
    val saveSize: Long?,
)

@Serializable
data class CreateLegacyTokenBody(val password: String)

@Serializable
data class CreateLegacyTokenResponse(val token: String)

@Serializable
data class ChangePasswordBody(val currentPassword: String, val newPassword: String)

@Serializable
data class ChangeUsernameBody(val password: String, val username: String)

@Serializable
data class RequestDeletionBody(val password: String)

@Serializable
data class FinishDeletionBody(val token: String)

@Serializable
data class ChangeOtherUsernameBody(val username: String)

@Serializable
data class PromoteAccountBody(val permissionLevel: Int)

@Serializable
data class BeginResetBody(val email: String, val verification: Boolean, val challenge: String)

@Serializable
data class ContinueResetBody(val token: String)

@Serializable
data class FinishVerificationBody(val token: String, val challenge: String)


@Serializable
data class FinishResetBody(val token: String, val accountId: Int, val password: String)

@Serializable
data class ManualVerificationBody(val reset: Boolean)

context(applicationData: ApplicationData)
fun Application.configureApiAccounts() {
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
                AuthManager.clearToken(token)
            } else {
                val result = AuthManager.checkToken(token)
                if (result != null) {
                    AuthManager.clearAllTokens(result.accountId)
                }
            }

            call.respond(buildJsonObject {
                put("success", true)
                put("message", "Successfully logged out!")
            })
        }
        rateLimit(RateLimitName("db")) {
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

                val accountData = AuthManager.checkLoginLimited(clientIp, username, password)
                val accountId = when (accountData) {
                    is AuthManager.AccountLoginResult.Success -> accountData.account.accountId
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Too many recent login attempts")
                    })

                    is AuthManager.AccountLoginResult.Disabled -> return@post call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Account disabled")
                    })

                    else -> return@post call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Incorrect credentials")
                    })
                }

                val token = AuthManager.createToken(accountId, clientIp)
                call.respond(buildJsonObject {
                    put("success", true)
                    put("message", "Successfully logged in!")
                    put("authkey", token)
                })
            }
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

            val result = AuthManager.checkToken(token) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Invalid token")
                })
                return@post
            }

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            AuthManager.createSession(result.accountId, clientIp)

            call.respond(buildJsonObject {
                    put("success", true)
                    put("message", "Session created!")
            })
        }
        get("/v2/accounts") {
            val query = call.request.queryParameters["query"] ?: ""
            val page = call.request.queryParameters["page"]?.toIntOrNull() ?: 0

            val count = (call.request.queryParameters["count"]?.toIntOrNull() ?: 25).coerceIn(1, 50)
            val byRecent = call.request.queryParameters["sort"] == "registered"

            call.respond(SuccessResponse(AccountsManager.searchAccounts(query, page, count, byRecent)))
        }

        rateLimit(RateLimitName("db")) {
            post("/v2/accounts/login") {
                val params = call.receive<LoginRequestData>()

                val clientIp = withContext(Dispatchers.IO) {
                    InetAddress.getByName(call.request.origin.remoteAddress)
                }

                val accountData = AuthManager.checkLoginLimited(clientIp, params.username, params.password)
                val accountId = when (accountData) {
                    is AuthManager.AccountLoginResult.Success -> accountData.account.accountId
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(
                        FailureResponse(
                            ApiRatelimitedError()
                        )
                    )

                    is AuthManager.AccountLoginResult.Disabled -> return@post call.respond(
                        FailureResponse(
                            ApiActivationRequiredError()
                        )
                    )

                    else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }

                val token = AuthManager.createToken(accountId, clientIp)
                call.respond(SuccessResponse(LoginResponseData(token)))
            }

            post("/v2/accounts/register") {
                val params = call.receive<RegisterRequestData>()

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                if (!AuthManager.validateCaptcha(params.challenge, clientIp, "register")) {
                    return@post call.respond(FailureResponse(ApiInvalidRequestError()))
                }

                if (AccountsManager.checkAccountLimit(clientIp) > 1) {
                    call.respond(FailureResponse(ApiRatelimitedError()))
                    return@post
                }

                val filteredUsername = WordFilter.filterAndCheck(params.username)
                    ?: return@post call.respond(FailureResponse(ApiInvalidRegistrationError(RegistrationResult.USERNAME_TAKEN)))

                val detailsCheck = AccountsManager.checkAccountDetails(filteredUsername, params.password, params.email)
                if (detailsCheck != RegistrationResult.SUCCESS) {
                    call.respond(FailureResponse(ApiInvalidRegistrationError(detailsCheck)))
                    return@post
                }

                val accountId =
                    AccountsManager.registerAccount(filteredUsername, params.password, params.email, clientIp)

                val user = UsersManager.createUser(null, filteredUsername)
                AccountsManager.updateAccountUser(accountId, user.userId)

                if (applicationData.generalConfig.accountVerification) {
                    val token = AccountsManager.beginReset(params.email, true)
                    EmailManager.sendAccountVerificationEmail(params.email, token)
                } else {
                    AccountsManager.verifyAccount(accountId, true)
                }

                call.respond(HttpStatusCode.Created)
            }
        }

        post("/v2/accounts/begin-reset") {
            val params = call.receive<BeginResetBody>()

            if (!AccountsManager.checkResetTime(params.email, params.verification)) {
                return@post call.respond(FailureResponse(ApiRatelimitedError()))
            }

            if (params.verification) {
                if (!AccountsManager.checkUnverifiedAccountsForEmail(params.email)) {
                    return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }
            } else {
                if (AccountsManager.getAccountsForEmail(params.email).isEmpty()) {
                    // perhaps a lie, for fun
                    return@post call.respond(HttpStatusCode.Created)
                }
            }

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            if (!AuthManager.validateCaptcha(params.challenge, clientIp, "reset")) {
                return@post call.respond(FailureResponse(ApiInvalidRequestError()))
            }

            val token = AccountsManager.beginReset(params.email, params.verification)

            val emailResult = if (params.verification) {
                EmailManager.sendAccountVerificationEmail(params.email, token)
            } else {
                EmailManager.sendPasswordResetEmail(params.email, token)
            }

            emailResult.fold(
                onSuccess = {
                    call.respond(HttpStatusCode.Created)
                },
                onFailure = { e ->
                    call.respond(FailureResponse(ApiInvalidEmailError()))
                }
            )
        }

        post("/v2/accounts/check-reset") {
            val params = call.receive<ContinueResetBody>()

            val accounts = AccountsManager.checkResetToken(params.token, false)
            call.respond(SuccessResponse(accounts))
        }

        post("/v2/accounts/finish-verification") {
            val params = call.receive<FinishVerificationBody>()

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            if (!AuthManager.validateCaptcha(params.challenge, clientIp, "reset-finish")) {
                return@post call.respond(FailureResponse(ApiInvalidRequestError()))
            }

            AccountsManager.verifyToken(params.token)
            call.respond(HttpStatusCode.NoContent)
        }

        post("/v2/accounts/finish-reset") {
            val params = call.receive<FinishResetBody>()
            val allowedAccounts = AccountsManager.checkResetToken(params.token, false)

            val checkResult = AccountsManager.checkPassword(params.password)
            if (checkResult != RegistrationResult.SUCCESS) {
                return@post call.respond(FailureResponse(ApiInvalidRegistrationError(checkResult)))
            }

            val actingId = allowedAccounts.find {
                it.id == params.accountId
            }?.id ?: return@post call.respond(FailureResponse(ApiUnauthorizedError()))

            AuthManager.changeAccountPassword(actingId, params.password)
            AuthManager.removeAllDevices(actingId)
            AuthManager.clearAuthAttempts(actingId)

            AccountsManager.clearResetToken(actingId)
            AccountsManager.verifyAccountEmail(actingId)

            /*
            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
            ActionsManager.insertAccountEdit(
                ActionsManager.ActionsUserIdentifier(ip = clientIp),
                actingId,
                ActionsManager.AccountEditData(
                    password = true,
                ),
                application
            )
            */
            call.respond(HttpStatusCode.NoContent)
        }
        post("/v2/accounts/finish-deletion") {
            val params = call.receive<FinishDeletionBody>()

            val account = AccountsManager.checkDeletionToken(params.token)
                ?: return@post call.respond(FailureResponse(ApiUnauthorizedError()))

            AuthManager.removeAllDevices(account)
            AccountsManager.queueDeletion(account)
            AccountsManager.clearDeletionToken(account)

            val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

            ActionsManager.insertAccountDelete(
                ActionsManager.ActionsUserIdentifier(
                    ip = clientIp
                ),
                account,
            )
            call.respond(HttpStatusCode.NoContent)
        }

        authenticate("api") {
            post("/v2/accounts/session") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                AuthManager.createSession(account.accountId, clientIp)

                call.respond(HttpStatusCode.Created)
            }
            post("/v2/accounts/create-legacy-token") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val params = call.receive<CreateLegacyTokenBody>()

                val username = AccountsManager.getAccountDetails(account.accountId)?.username!!

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

                when (AuthManager.checkLoginLimited(clientIp, username, params.password)) {
                    is AuthManager.AccountLoginResult.Success -> {}
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(FailureResponse(ApiRatelimitedError()))
                    else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }

                val token = AuthManager.assignGJP2Token(account.accountId)

                call.respond(SuccessResponse(CreateLegacyTokenResponse(token)))
            }

            get("/v2/accounts/extra-info") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val hasLegacyToken = AuthManager.checkGJP2Token(account.accountId)
                val devices = AuthManager.getDevices(account.accountId)

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                val hasSession = AuthManager.checkSession(account.accountId, clientIp) != null

                val (email, emailVerified, saveSize) = AccountsManager.getExtraAccountInfo(account.accountId)

                call.respond(SuccessResponse(ExtraAccountInfo(
                    devices,
                    hasLegacyToken,
                    hasSession,
                    email,
                    emailVerified,
                    saveSize
                )))
            }

            get("/v2/accounts/devices") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))

                call.respond(SuccessResponse(AuthManager.getDevices(account.accountId)))
            }

            delete("/v2/accounts/devices/{token}") {
                val token = Uuid.parseOrNull(call.parameters["token"] ?: "")
                    ?: return@delete call.respond(FailureResponse(ApiInvalidRequestError()))

                AuthManager.clearDevice(token)

                call.respond(HttpStatusCode.NoContent)
            }

            post("/v2/accounts/logout") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val allDevices = call.queryParameters["all"].toBoolean()

                if (!allDevices) {
                    AuthManager.clearDevice(account.device)
                } else {
                    AuthManager.clearAllTokens(account.accountId)
                }

                call.respond(HttpStatusCode.NoContent)
            }
            post("/v2/accounts/change-username") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val params = call.receive<ChangeUsernameBody>()

                val accountInfo = AccountsManager.getAccountDetails(account.accountId)!!

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

                when (AuthManager.checkLoginLimited(clientIp, accountInfo.username, params.password)) {
                    is AuthManager.AccountLoginResult.Success -> {}
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(FailureResponse(ApiRatelimitedError()))
                    else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }

                val username = WordFilter.filterAndCheck(params.username)
                    ?: return@post call.respond(FailureResponse(ApiInvalidRegistrationError(RegistrationResult.GENERIC)))

                val checkResult = AccountsManager.checkUsername(username)
                if (checkResult != RegistrationResult.SUCCESS) {
                    return@post call.respond(FailureResponse(ApiInvalidRegistrationError(checkResult)))
                }

                if (accountInfo.userId != null) {
                    UsersManager.updateUsername(accountInfo.userId, username)
                }

                AccountsManager.updateAccountName(accountInfo.accountId, username)

                ActionsManager.insertAccountEdit(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        userId = accountInfo.userId,
                        ip = clientIp
                    ),
                    accountInfo.accountId,
                    ActionsManager.AccountEditData(
                        username = username,
                    ),
                )

                call.respond(HttpStatusCode.NoContent)
            }
            post("/v2/accounts/change-password") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val params = call.receive<ChangePasswordBody>()

                val accountInfo = AccountsManager.getAccountDetails(account.accountId)!!

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

                when (AuthManager.checkLoginLimited(clientIp, accountInfo.username, params.currentPassword)) {
                    is AuthManager.AccountLoginResult.Success -> {}
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(FailureResponse(ApiRatelimitedError()))
                    else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }

                val checkResult = AccountsManager.checkPassword(params.newPassword)
                if (checkResult != RegistrationResult.SUCCESS) {
                    return@post call.respond(FailureResponse(ApiInvalidRegistrationError(checkResult)))
                }

                AuthManager.changeAccountPassword(account.accountId, params.newPassword)
                AuthManager.removeAllDevices(account.accountId)
                AuthManager.clearAuthAttempts(account.accountId)

                /*
                ActionsManager.insertAccountEdit(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        userId = accountInfo.userId,
                        ip = clientIp
                    ),
                    accountInfo.accountId,
                    ActionsManager.AccountEditData(
                        password = true,
                    ),
                )
                */
                call.respond(HttpStatusCode.NoContent)
            }
            post("/v2/accounts/request-deletion") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                // don't allow mods to delete their accounts
                if (account.permissions >= 1) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val params = call.receive<RequestDeletionBody>()

                val accountInfo = AccountsManager.getAccountDetails(account.accountId)!!

                if (!AccountsManager.checkDeletionTime(account.accountId)) {
                    return@post call.respond(FailureResponse(ApiRatelimitedError()))
                }

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

                when (AuthManager.checkLoginLimited(clientIp, accountInfo.username, params.password)) {
                    is AuthManager.AccountLoginResult.Success -> {}
                    is AuthManager.AccountLoginResult.Limited -> return@post call.respond(FailureResponse(ApiRatelimitedError()))
                    else -> return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))
                }

                val token = AccountsManager.beginDeletion(account.accountId)

                val email = AccountsManager.getExtraAccountInfo(account.accountId).first

                val emailResult = EmailManager.sendDeletionConfirmationEmail(email, token)

                emailResult.fold(
                    onSuccess = {
                        call.respond(HttpStatusCode.Created)
                    },
                    onFailure = {
                        call.respond(FailureResponse(ApiInvalidEmailError()))
                    }
                )
            }

            post("/v2/accounts/{id}/verify") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val targetAccountId = call.parameters["id"]?.toIntOrNull()
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val params = call.receive<ManualVerificationBody>()

                val minimumPermissions = if (params.reset) 3 else 1
                if (account.permissions < minimumPermissions) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                AccountsManager.verifyAccount(targetAccountId, !params.reset)
                if (params.reset) {
                    AuthManager.removeAllDevices(targetAccountId)
                }

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertAccountEdit(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        ip = clientIp
                    ),
                    targetAccountId,
                    ActionsManager.AccountEditData(
                        verified = !params.reset,
                    ),
                )

                call.respond(HttpStatusCode.NoContent)
            }

            post("/v2/accounts/{id}/change-username") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                if (account.permissions < 3) {
                    return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val targetAccountId = call.parameters["id"]?.toIntOrNull()
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val accountInfo = AccountsManager.getAccountDetails(targetAccountId)!!

                val params = call.receive<ChangeOtherUsernameBody>()

                val username = WordFilter.clean(params.username)

                val checkResult = AccountsManager.checkUsername(username)
                if (checkResult != RegistrationResult.SUCCESS) {
                    return@post call.respond(FailureResponse(ApiInvalidRegistrationError(checkResult)))
                }

                if (accountInfo.userId != null) {
                    UsersManager.updateUsername(accountInfo.userId, username)
                }

                AccountsManager.updateAccountName(accountInfo.accountId, username)
                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)

                ActionsManager.insertAccountEdit(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        ip = clientIp
                    ),
                    accountInfo.accountId,
                    ActionsManager.AccountEditData(
                        username = username,
                    ),
                )

                call.respond(HttpStatusCode.NoContent)
            }

            post("/v2/accounts/{id}/promote") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@post call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val targetAccountId = call.parameters["id"]?.toIntOrNull()
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                val targetDetails = AccountsManager.getAccountDetails(targetAccountId)
                    ?: return@post call.respond(HttpStatusCode.NotFound)

                val userDetails = AccountsManager.getAccountDetails(account.accountId)!!

                val params = call.receive<PromoteAccountBody>()

                if (targetAccountId == account.accountId) {
                    return@post call.respond(FailureResponse(ApiActivationRequiredError()))
                }

                // owners can do what they want
                if (account.permissions <= 2) {
                    if (targetDetails.permissionLevel >= account.permissions) {
                        return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                    }

                    if (params.permissionLevel >= account.permissions) {
                        return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                    }

                    // probably redundant
                    if (account.permissions < 1) {
                        return@post call.respond(FailureResponse(ApiUnauthorizedError()))
                    }
                }

                AccountsManager.promoteAccount(targetAccountId, params.permissionLevel)

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertAccountEdit(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        userId = null,
                        ip = clientIp
                    ),
                    targetAccountId,
                    ActionsManager.AccountEditData(
                        permissionLevel = params.permissionLevel,
                    ),
                )

                val levelName = when (params.permissionLevel) {
                    0 -> "member"
                    1 -> "moderator"
                    2 -> "admin"
                    3 -> "owner"
                    else -> "unknown"
                }

                val actionType = if (params.permissionLevel >= targetDetails.permissionLevel)
                    "promoted" else "demoted"

                ActionsManager.postGenericWebhook(
                    ActionsManager.WebhookType.PUBLIC_ACTIONS,
                    "Action - Promote",
                    "User ${targetDetails.username} has been $actionType to $levelName!",
                    actionBy = RateWebhookActionBy(
                        name = userDetails.username,
                        id = account.accountId,
                    ),
                )

                call.respond(HttpStatusCode.NoContent)
            }

            delete("/v2/accounts/{id}") {
                val account = call.principal<GJAccountPrincipal>()
                    ?: return@delete call.respond(FailureResponse(ApiInvalidCredentialsError()))

                val targetAccountId = call.parameters["id"]?.toIntOrNull()
                    ?: return@delete call.respond(FailureResponse(ApiInvalidRequestError()))

                val targetDetails = AccountsManager.getAccountDetails(targetAccountId)
                    ?: return@delete call.respond(HttpStatusCode.NotFound)

                if (account.permissions <= 2 || targetDetails.permissionLevel >= 1) {
                    return@delete call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                AccountsManager.queueDeletion(targetAccountId)
                AuthManager.removeAllDevices(targetAccountId)

                val clientIp = InetAddress.getByName(call.request.origin.remoteAddress)
                ActionsManager.insertAccountDelete(
                    ActionsManager.ActionsUserIdentifier(
                        accountId = account.accountId,
                        userId = null,
                        ip = clientIp
                    ),
                    targetAccountId,
                )

                call.respond(HttpStatusCode.NoContent)
            }
        }
        authenticate("api", optional = true) {
            get("/v2/accounts/{id}") {
                val accountId = if (call.parameters["id"] == "me") {
                    call.principal<GJAccountPrincipal>()?.accountId
                        ?: return@get call.respond(FailureResponse(ApiInvalidCredentialsError()))
                } else {
                    call.parameters["id"]?.toIntOrNull()
                        ?: return@get call.respond(FailureResponse(ApiInvalidRequestError()))
                }

                val details = AccountsManager.getAccountDetails(accountId)
                    ?: return@get call.respond(HttpStatusCode.NotFound)

                if (details.userId != null) {
                    val userData = UsersManager.getUserInfo(details.userId, 19, false)
                    call.respond(SuccessResponse(MeResponseData(details.accountId, details.userId, details.username, userData, details.permissionLevel)))
                } else {
                    call.respond(SuccessResponse(MeResponseData(details.accountId, details.userId, details.username, null, details.permissionLevel)))
                }
            }
        }
    }
}
