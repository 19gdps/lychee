package dev.xyze.lychee

import io.ktor.server.application.*
import dev.xyze.lychee.services.AccountsService
import dev.xyze.lychee.services.UsersService
import io.ktor.server.auth.*
import dev.xyze.lychee.plugins.*
import io.ktor.server.plugins.doublereceive.*
import io.ktor.server.plugins.forwardedheaders.*

fun Application.configureAuthentication(accountsServiceInst: AccountsService, usersServiceInst: UsersService) {
    install(XForwardedHeaders)
    install(DoubleReceive)
    install(Authentication) {
        gjauth("base") {
            accountsService = accountsServiceInst
            usersService = usersServiceInst
        }
        gjauth("optional") {
            accountsService = accountsServiceInst
            usersService = usersServiceInst
            optional = true
        }
        bearer("api") {
            authenticate { tokenChallenge ->
                accountsServiceInst.checkToken(tokenChallenge.token)
                    ?.run { GJAccountPrincipal(accountId) }
            }
        }
    }
}
