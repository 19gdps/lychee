package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import dev.xyze.lychee.services.AccountsService
import dev.xyze.lychee.services.AuthService
import dev.xyze.lychee.services.UsersService

suspend fun registerAccountInner(userName: String, password: String, email: String, accountsService: AccountsService): Int {
    val detailsCheck = accountsService.checkAccountDetails(userName, password, email)
    if (detailsCheck < 0) {
        return detailsCheck
    }

    // promote the first account created to the highest permissions level
    val accountId = accountsService.registerAccount(userName, password, email)!!
    if (!accountsService.checkForOwner()) {
        accountsService.promoteAccount(accountId, 3)
    }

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

suspend fun loginAccount(
    call: RoutingCall,
    accountsService: AccountsService,
    usersService: UsersService,
    authService: AuthService,
): String {
    // udid=%s&userName=%s&password=%s&secret=
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val udid = formParameters["udid"]!!
    val password = formParameters["password"]!!

    val baseAccount = usersService.getUser(udid, userName)!!

    val (accountId, userId) = authService.checkLogin(userName, password)
        ?: return "-1"

    if (baseAccount.accountId != null && accountId != baseAccount.accountId) {
        return "-10"
    }

    if (userId == null) {
        accountsService.updateAccountUser(accountId, baseAccount.userId)
        usersService.clearUserDevice(baseAccount.userId)
        return "$accountId,${baseAccount.userId}"
    }

    if (baseAccount.userId != userId) {
        usersService.mergeUser(baseAccount.userId, userId)
    }

    // update user's name to reflect account name, if they don't match
    if (baseAccount.userName != userName) {
        usersService.updateUsername(userId, userName)
    }

    return "$accountId,$userId"
}

suspend fun backupAccount(call: RoutingCall, accountsService: AccountsService, authService: AuthService): String {
    // userName=%s&password=%s&saveData=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val password = formParameters["password"]!!

    val (accountId, _) = authService.checkLogin(userName, password) ?:
        return "-2"

    val saveData = formParameters["saveData"]!!
    val saveMaxSize = 2 shl 25
    if (saveData.length > saveMaxSize) {
        return "-1"
    }

    accountsService.backupSaveData(accountId, saveData)

    return "1"
}

suspend fun syncAccount(call: RoutingCall, accountsService: AccountsService, authService: AuthService): String {
    // userName=%s&password=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw IllegalArgumentException("invalid secret")
    }

    val userName = formParameters["userName"]!!
    val password = formParameters["password"]!!

    val (accountId, _) = authService.checkLogin(userName, password) ?:
        return "-2"

    return accountsService.getSaveData(accountId) ?: "-1"
}

fun Application.configureAccounts(accountsService: AccountsService, usersService: UsersService, authService: AuthService) {
    routing {
        post("/accounts/backupGJAccount.php") {
            try {
                call.respondText(backupAccount(call, accountsService, authService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/accounts/syncGJAccount.php") {
            try {
                call.respondText(syncAccount(call, accountsService, authService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/accounts/loginGJAccount.php") {
            try {
                call.respondText(loginAccount(call, accountsService, usersService, authService))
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
