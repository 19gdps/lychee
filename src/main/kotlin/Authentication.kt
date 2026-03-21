package dev.xyze.lychee

import io.ktor.server.application.*
import dev.xyze.lychee.services.UsersService
import io.ktor.server.auth.*
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.services.AuthService
import io.ktor.server.plugins.doublereceive.*
import io.ktor.server.plugins.forwardedheaders.*

fun Application.configureAuthentication(
    usersServiceInst: UsersService,
    authServiceInst: AuthService,
    cronToken: String? = null,
) {
    install(XForwardedHeaders)
    install(DoubleReceive)
    install(Authentication) {
        gjauth("base") {
            usersService = usersServiceInst
            authService = authServiceInst
        }
        gjauth("optional") {
            usersService = usersServiceInst
            authService = authServiceInst
            optional = true
        }
        bearer("api") {
            authenticate { tokenChallenge ->
                authServiceInst.checkToken(tokenChallenge.token)
                    ?.run { GJAccountPrincipal(accountId, permissionLevel) }
            }
        }
        bearer("cron") {
            authenticate { tokenChallenge ->
                if (!cronToken.isNullOrEmpty() && cronToken == tokenChallenge.token) {
                    true
                } else {
                    val userPermissions = authServiceInst.checkToken(tokenChallenge.token)?.permissionLevel ?: 0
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
