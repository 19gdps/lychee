package dev.xyze.lychee

import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import dev.xyze.lychee.plugins.gjauth
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.plugins.doublereceive.*
import io.ktor.server.plugins.forwardedheaders.*

context(applicationDataInst: ApplicationData)
fun Application.configureAuthentication(
    cronToken: String? = null,
) {
    // allow unauthenticated get only (which blocks gd api requests from cors)
    install(CORS) {
        allowMethod(HttpMethod.Options)
        allowMethod(HttpMethod.Head)
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Query)
        anyHost()
    }

    install(XForwardedHeaders) {
        useLastProxy()
    }

    install(DoubleReceive)
    install(Authentication) {
        gjauth("base") {
            applicationData = applicationDataInst
        }
        bearer("api") {
            authenticate { tokenChallenge ->
                AuthManager.checkToken(tokenChallenge.token)
                    ?.run { GJAccountPrincipal(accountId, permissionLevel, deviceId) }
            }
        }
        bearer("cron") {
            authenticate { tokenChallenge ->
                if (!cronToken.isNullOrEmpty() && cronToken == tokenChallenge.token) {
                    true
                } else {
                    val userPermissions = AuthManager.checkToken(tokenChallenge.token)
                        ?.permissionLevel ?: 0
                    if (userPermissions >= 2) {
                        true
                    } else {
                        null
                    }
                }
            }
        }
    }
}
