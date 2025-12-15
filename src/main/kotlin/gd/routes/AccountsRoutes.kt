package dev.xyze.lychee.gd.routes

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

suspend fun registerAccountInner(userName: String, password: String, email: String, accountsService: AccountsService): Int {
    val validEmail = email.all { c ->
        c.isLetterOrDigit() || "-_@.".contains(c)
    }

    if (email.isEmpty() || !validEmail) {
        return -6
    }

    // error -3: email in use

    val passCheck = accountsService.checkPassword(password)
    if (passCheck < 0) {
        return passCheck
    }

    val nameCheck = accountsService.checkUsername(userName)
    if (nameCheck < 0) {
        return nameCheck
    }

    accountsService.registerAccount(userName, password, email)

    return 1
}

suspend fun registerAccount(call: RoutingCall, accountsService: AccountsService): String {
    // userName=%s&password=%s&email=%s&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val password = formParameters["password"]!!
    val email = formParameters["email"]!!

    return registerAccountInner(userName, password, email, accountsService).toString()
}

suspend fun loginAccount(call: RoutingCall, accountsService: AccountsService, usersService: UsersService): String {
    // udid=%s&userName=%s&password=%s&secret=
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val udid = formParameters["udid"]!!
    val password = formParameters["password"]!!

    val (baseUserId, existingAccount, nickname) = usersService.getUser(udid, userName)!!

    val (accountId, userId) = accountsService.checkLogin(userName, password)
        ?: return "-1"

    if (existingAccount != null && accountId != existingAccount) {
        return "-10"
    }

    if (userId == null) {
        accountsService.updateAccountUser(accountId, baseUserId)
        return "$accountId,$baseUserId"
    }

    if (baseUserId != userId) {
        usersService.mergeUser(baseUserId, userId)
    }

    // update user's name to reflect account name, if they don't match
    if (nickname != userName) {
        usersService.updateUsername(userId, userName)
    }

    return "$accountId,$userId"
}

suspend fun backupAccount(call: RoutingCall, accountsService: AccountsService): String {
    // userName=%s&password=%s&saveData=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val password = formParameters["password"]!!

    val (accountId, _) = accountsService.checkLogin(userName, password) ?:
        return "-2"

    val saveData = formParameters["saveData"]!!
    val saveMaxSize = 2 shl 25
    if (saveData.length > saveMaxSize) {
        return "-1"
    }

    accountsService.backupSaveData(accountId, saveData)

    return "1"
}

suspend fun syncAccount(call: RoutingCall, accountsService: AccountsService): String {
    // userName=%s&password=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val password = formParameters["password"]!!

    val (accountId, _) = accountsService.checkLogin(userName, password) ?:
        return "-2"

    return accountsService.getSaveData(accountId) ?: "-1"
}

fun Application.configureAccounts(accountsService: AccountsService, usersService: UsersService) {
    routing {
        post("/accounts/backupGJAccount.php") {
            try {
                call.respondText(backupAccount(call, accountsService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/accounts/syncGJAccount.php") {
            try {
                call.respondText(syncAccount(call, accountsService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/accounts/loginGJAccount.php") {
            try {
                call.respondText(loginAccount(call, accountsService, usersService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/accounts/registerGJAccount.php") {
            try {
                call.respondText(registerAccount(call, accountsService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
    }
}
