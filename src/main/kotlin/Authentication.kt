package dev.xyze.lychee

import dev.xyze.lychee.managers.AuthManager
import io.ktor.server.application.*
import io.ktor.server.auth.*
import dev.xyze.lychee.plugins.*
import io.ktor.server.plugins.doublereceive.*
import io.ktor.server.plugins.forwardedheaders.*

context(applicationDataInst: ApplicationData)
fun Application.configureAuthentication(
    cronToken: String? = null,
) {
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

        val metricsToken = applicationDataInst.generalConfig.analyticsToken
        bearer("metrics") {
            authenticate { challenge ->
                if (!metricsToken.isNullOrEmpty() && metricsToken == challenge.token) {
                    true
                } else {
                    null
                }
            }
        }
    }
}
