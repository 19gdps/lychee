package dev.xyze.lychee.plugins

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.managers.UsersManager
import io.ktor.server.auth.*
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.plugins.origin
import dev.xyze.lychee.utils.WordFilter
import io.ktor.server.request.ContentTransformationException
import io.ktor.server.request.receive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import kotlin.uuid.Uuid

data class GJUserPrincipal(val userId: Int, val accountId: Int?, val permissions: Int)

data class GJAccountPrincipal(
    val accountId: Int,
    val permissions: Int,
    val device: Uuid
)

class GJAuthenticationProvider internal constructor(config: Config) : AuthenticationProvider(config) {
    private var applicationData = config.applicationData!!

    override suspend fun onAuthenticate(context: AuthenticationContext): Unit = context(applicationData) {
        val call = context.call
        val postParameters = try {
            call.receive<Parameters?>()
        } catch (_: ContentTransformationException) {
            null
        }

        var cause: AuthenticationFailedCause = AuthenticationFailedCause.InvalidCredentials
        var principal: GJUserPrincipal? = null

        val authorizationHeader = call.request.headers[HttpHeaders.Authorization]
        if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            val token = authorizationHeader.substringAfter("Bearer ")
            val tokenCheck = AuthManager.checkToken(token)
            
            if (tokenCheck != null) {
                // the userid should be present for an ingame user, but good to have the fallback anyways
                val userId = tokenCheck.userId
                if (userId != null) {
                    context.principal(name, GJUserPrincipal(
                        userId, tokenCheck.accountId, tokenCheck.permissionLevel
                    ))
                    return
                }
            }
        }

        // udid=%s&accountID=%i&userName=%s
        val udid = postParameters?.get("udid")
        val accountId = postParameters?.get("accountID")
            ?.toIntOrNull()
            ?.takeUnless { it == 0 }
        val userName = postParameters?.get("userName")
        val gjp2 = postParameters?.get("gjp2")

        if (accountId == null) {
            if (udid.isNullOrBlank()) {
                cause = AuthenticationFailedCause.NoCredentials
            } else {
                val filteredName = if (userName != null) WordFilter.filterAndCheck(userName) else null
                val result = UsersManager.getUser(udid, filteredName)
                if (result != null && result.accountId == null) { // block registered users from unregistered auth
                    // update username if name received in post is different
                    if (!filteredName.isNullOrEmpty() && result.userName != filteredName) {
                        UsersManager.updateUsername(result.userId, filteredName)
                    }

                    principal = GJUserPrincipal(result.userId, null, 0)
                } else {
                    cause = AuthenticationFailedCause.NoCredentials
                }
            }
        } else {
            if (gjp2 != null) {
                val result = AuthManager.checkGJP2(accountId, gjp2)
                if (result?.userId != null) {
                    principal = GJUserPrincipal(result.userId, result.accountId, result.permissionLevel)
                }
            } else {
                val clientIp = withContext(Dispatchers.IO) {
                    InetAddress.getByName(call.request.origin.remoteAddress)
                }

                val result = AuthManager.checkSession(accountId, clientIp)
                if (result?.userId != null) {
                    principal = GJUserPrincipal(
                        result.userId, accountId, result.permissionLevel
                    )
                } else {
                    // deliberately ignore auth failures with missing sessions
                    cause = AuthenticationFailedCause.NoCredentials
                }
            }
        }

        if (principal != null) {
            context.principal(name, principal)
            return
        }

        context.challenge("GJAuth", cause) { challenge, cCall ->
            cCall.respond("-1")
            if (!challenge.completed) {
                challenge.complete()
            }
        }
    }

    class Config internal constructor(name: String?) : AuthenticationProvider.Config(name) {
        var applicationData: ApplicationData? = null

        internal fun build() = GJAuthenticationProvider(this)
    }
}

fun AuthenticationConfig.gjauth(
    name: String? = null,
    configure: GJAuthenticationProvider.Config.() -> Unit
) {
    val provider = GJAuthenticationProvider.Config(name).apply(configure).build()
    register(provider)
}
