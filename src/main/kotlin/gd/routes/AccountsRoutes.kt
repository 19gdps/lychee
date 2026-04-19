package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.managers.UsersManager
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import dev.xyze.lychee.services.AccountsService
import dev.xyze.lychee.services.AuthService
import dev.xyze.lychee.utils.WordFilter

suspend fun registerAccountInner(userName: String, password: String, email: String, accountsService: AccountsService): Int {
    val filteredUsername = WordFilter.filter(userName)

    val detailsCheck = accountsService.checkAccountDetails(filteredUsername, password, email)
    if (detailsCheck < 0) {
        throw GJError(detailsCheck)
    }

    // promote the first account created to the highest permissions level
    val accountId = accountsService.registerAccount(filteredUsername, password, email)
    if (!accountsService.checkForOwner()) {
        accountsService.promoteAccount(accountId, 3)
    }

    return 1
}

suspend fun registerAccount(call: RoutingCall, accountsService: AccountsService): String {
    // userName=%s&password=%s&email=%s&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val password = assertGJNonNull(formParameters["password"])
    val email = assertGJNonNull(formParameters["email"])

    return registerAccountInner(userName, password, email, accountsService).toString()
}

suspend fun loginAccount(
    call: RoutingCall,
    accountsService: AccountsService,
    authService: AuthService,
    application: ApplicationData,
): String {
    // udid=%s&userName=%s&password=%s&secret=
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val udid = assertGJNonNull(formParameters["udid"])
    val password = assertGJNonNull(formParameters["password"])

    val baseAccount = UsersManager.getUser(udid, userName, application)!!

    val (accountId, userId) = authService.checkLogin(userName, password)
        ?: throw GJError(-1)

    if (baseAccount.accountId != null && accountId != baseAccount.accountId) {
        throw GJError(-10)
    }

    if (userId == null) {
        accountsService.updateAccountUser(accountId, baseAccount.userId)
        UsersManager.clearUserDevice(baseAccount.userId, application)
        return "$accountId,${baseAccount.userId}"
    }

    if (baseAccount.userId != userId) {
        UsersManager.mergeUser(baseAccount.userId, userId, application)
    }

    // update user's name to reflect account name, if they don't match
    if (baseAccount.userName != userName) {
        UsersManager.updateUsername(userId, userName, application)
    }

    return "$accountId,$userId"
}

suspend fun backupAccount(call: RoutingCall, accountsService: AccountsService, authService: AuthService): String {
    // userName=%s&password=%s&saveData=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val password = assertGJNonNull(formParameters["password"])

    val (accountId, _) = authService.checkLogin(userName, password) ?:
        throw GJError(-2)

    val saveData = assertGJNonNull(formParameters["saveData"])
    val saveMaxSize = 2 shl 25
    if (saveData.length > saveMaxSize) {
        throw GJError(-1)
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
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val password = assertGJNonNull(formParameters["password"])

    val (accountId, _) = authService.checkLogin(userName, password) ?:
        throw GJError(-2)

    return accountsService.getSaveData(accountId)
        ?: throw GJError(-1)
}

fun Application.configureAccounts(accountsService: AccountsService, authService: AuthService, application: ApplicationData) {
    routing {
        post("/accounts/backupGJAccount.php") {
            call.respondText(backupAccount(call, accountsService, authService))
        }
        post("/accounts/syncGJAccount.php") {
            call.respondText(syncAccount(call, accountsService, authService))
        }
        post("/accounts/loginGJAccount.php") {
            call.respondText(loginAccount(call, accountsService, authService, application))
        }
        post("/accounts/registerGJAccount.php") {
            call.respondText(registerAccount(call, accountsService))
        }
    }
}
