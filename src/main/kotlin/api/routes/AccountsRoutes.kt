package dev.xyze.lychee.api.routes

import io.ktor.server.application.*
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.services.AccountsService
import dev.xyze.lychee.services.UsersService
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import io.ktor.server.plugins.origin

fun Application.configureApiAccounts(accountsService: AccountsService, usersService: UsersService) {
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
                accountsService.clearToken(token)
            } else {
                val result = accountsService.checkToken(token)
                if (result != null) {
                    accountsService.clearAllTokens(result.accountId)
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

            val (accountId, _) = accountsService.checkLogin(username, password) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Incorrect credentials")
                })
                return@post
            }

            val clientIp = call.request.origin.remoteAddress
            val token = accountsService.createToken(accountId, clientIp)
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

            val result = accountsService.checkToken(token) ?: run {
                call.respond(buildJsonObject {
                        put("success", false)
                        put("error", "Invalid token")
                })
                return@post
            }

            val clientIp = call.request.origin.remoteAddress
            accountsService.createSession(result.accountId, clientIp)

            call.respond(buildJsonObject {
                    put("success", true)
                    put("message", "Session created!")
            })
        }
    }
}
