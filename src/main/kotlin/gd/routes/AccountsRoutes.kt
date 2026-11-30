package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.format.GJEncoderOptions
import dev.xyze.lychee.format.encodeToGJFormat
import dev.xyze.lychee.gd.GDPSUserAgent
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJMapPack
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.AccountsManager.RegistrationResult
import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.managers.EmailManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJUserPrincipal
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import dev.xyze.lychee.utils.WordFilter
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.zip.Deflater
import kotlin.io.encoding.Base64
import kotlin.math.min

context(application: ApplicationData)
suspend fun registerAccountInner(userName: String, password: String, email: String, ip: InetAddress): Int {
    if (AccountsManager.checkAccountLimit(ip) > 1) {
        throw GJError(-1)
    }

    val filteredUsername = WordFilter.filterAndCheck(userName) ?: throw GJError(-2)

    val detailsCheck = AccountsManager.checkAccountDetails(filteredUsername, password, email)
    if (detailsCheck != RegistrationResult.SUCCESS) {
        throw GJError(detailsCheck.gjError)
    }

    val accountId = AccountsManager.registerAccount(filteredUsername, password, email, ip)

    val user = UsersManager.createUser(null, filteredUsername)
    AccountsManager.updateAccountUser(accountId, user.userId)

    if (application.generalConfig.accountVerification) {
        val token = AccountsManager.beginReset(email, true)
        EmailManager.sendAccountVerificationEmail(email, token)
    } else {
        AccountsManager.verifyAccount(accountId, true)
    }

    return 1
}

context(_: ApplicationData)
suspend fun registerAccount(call: RoutingCall): String {
    // userName=%s&password=%s&email=%s&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val password = assertGJNonNull(formParameters["password"])
    val email = assertGJNonNull(formParameters["email"])

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    return registerAccountInner(userName, password, email, clientIp).toString()
}

context(_: ApplicationData)
suspend fun loginAccount(call: RoutingCall): String {
    // udid=%s&userName=%s&password=%s&secret=
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val loginName = assertGJNonNull(formParameters["userName"])
    val udid = formParameters["udid"]

    // we want to do the rest of validation first
    val hasLoginInfo = formParameters.contains("password") || formParameters.contains("gjp2")
    if (!hasLoginInfo) {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

     val loginResult = if (formParameters.contains("password")) {
        val password = formParameters["password"]!!
        AuthManager.checkLoginLimited(clientIp, loginName, password)
    } else {
        val gjp2 = formParameters["gjp2"]!!
        AuthManager.checkGJP2Limited(clientIp, loginName, gjp2)
    }

    val (accountId, userId) = when (loginResult) {
        is AuthManager.AccountLoginResult.Success -> loginResult.account
        is AuthManager.AccountLoginResult.Limited -> throw GJError(-11)
        is AuthManager.AccountLoginResult.Disabled -> throw GJError(-12)
        else -> throw GJError(-11)
    }

    // silly thing for pre u9, allow making sessions ingame through requests that actually have auth
    if (formParameters.contains("password") && GDPSUserAgent.parse(call.request.userAgent()) == null) {
        AuthManager.createSession(accountId, clientIp)
    }

    // can't trust the username given (in case capitalization differs...)
    val userName = AccountsManager.getAccountDetails(accountId)!!.username

    // block the wine udid (old 1.9 bug)
    val deviceUser = if (udid.isNullOrEmpty() || udid == "S15210001000") null
        else UsersManager.getUser(udid, userName)!!

    // update user's name to reflect account name, if they don't match
    if (userId != null) {
        // account already has a user, which we're either returning or merging into
        val currentName = UsersManager.getUserFromID(userId)!!.userName
        if (currentName != userName) {
            UsersManager.updateUsername(userId, userName)
        }
    } else if (deviceUser != null && userName != deviceUser.userName) {
        // account has no user, so we're performing a user move and thus need this user to be correct
        UsersManager.updateUsername(deviceUser.userId, userName)
    }

    if (userId != null && deviceUser == null) {
        return "$accountId,$userId"
    }

    if (deviceUser == null) {
        // create a new user and assign
        val newUser = UsersManager.createUser(null, userName)
        AccountsManager.updateAccountUser(accountId, newUser.userId)

        return "$accountId,${newUser.userId}"
    }

    // there should never be a case in which getUser returns a linked account, as those users have their device id cleared
    if (deviceUser.accountId != null && accountId != deviceUser.accountId) {
        throw GJError(-10)
    }

    if (userId == null) {
        AccountsManager.updateAccountUser(accountId, deviceUser.userId)
        UsersManager.clearUserDevice(deviceUser.userId)

        return "$accountId,${deviceUser.userId}"
    }

    if (deviceUser.userId != userId) {
        UsersManager.mergeUser(deviceUser.userId, userId)
    }

    return "$accountId,$userId"
}

context(_: ApplicationData)
suspend fun backupAccount(call: RoutingCall): String {
    // userName=%s&password=%s&saveData=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val password = assertGJNonNull(formParameters["password"])

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val loginResult = AuthManager.checkLoginLimited(clientIp, userName, password)
    val (accountId, _) = when (loginResult) {
        is AuthManager.AccountLoginResult.Success -> loginResult.account
        is AuthManager.AccountLoginResult.Limited -> throw GJError(-5)
        else -> throw GJError(-2)
    }

    if (GDPSUserAgent.parse(call.request.userAgent()) == null) {
        AuthManager.createSession(accountId, clientIp)
    }

    val saveData = assertGJNonNull(formParameters["saveData"])
    if (saveData.isEmpty()) {
        throw GJError(-1)
    }

    val saveMaxSize = 2 shl 25 // 64 MiB
    if (saveData.length > saveMaxSize) {
        throw GJError(-1)
    }

    AccountsManager.backupSaveData(accountId, saveData)

    return "1"
}

context(_: ApplicationData)
suspend fun syncAccount(call: RoutingCall): String {
    // userName=%s&password=%s&secret=%s
    // gamemanager;cclocallevels
    // -2 = login failed
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val password = assertGJNonNull(formParameters["password"])

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val loginResult = AuthManager.checkLoginLimited(clientIp, userName, password)
    val (accountId, _) = when (loginResult) {
        is AuthManager.AccountLoginResult.Success -> loginResult.account
        is AuthManager.AccountLoginResult.Limited -> throw GJError(-5)
        else -> throw GJError(-2)
    }

    if (GDPSUserAgent.parse(call.request.userAgent()) == null) {
        AuthManager.createSession(accountId, clientIp)
    }

    return AccountsManager.getSaveData(accountId)
        ?: throw GJError(-1)
}

fun compressString(s: String): String {
    val deflater = Deflater()
    deflater.setInput(s.toByteArray())
    deflater.finish()

    val compressedBytes = ByteArrayOutputStream().use { outputStream ->
        val buffer = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            outputStream.write(buffer, 0, count)
        }
        outputStream.toByteArray()
    }

    deflater.end()
    return Base64.UrlSafe.encode(compressedBytes)
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun syncAccountNew(call: RoutingCall): String {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userInfo = call.principal<GJUserPrincipal>()!!
    if (userInfo.accountId == null) {
        throw GJError(-5)
    }

    val gameVersion = formParameters["gameVersion"]?.toIntOrNull() ?: 19
    val binaryVersion = formParameters["binaryVersion"]?.toIntOrNull() ?: 34

    val saveData = AccountsManager.getSaveData(userInfo.accountId)
        ?: throw GJError(-1)

    // for some reason the "random string" appears to always be valid base64 data?
    val randomString = "NkYqMmtOZTM4aDJEYiFK"

    val verifyData = LevelsManager.getAllMapPacks()
    val packString = verifyData.items.joinToString("|") {
        encodeToGJFormat(
            GJMapPack.fromApiPack(it),
            GJEncoderOptions(additionalEscapes = listOf("|", "#"))
        )
    }

    val finalPackString = randomString + compressString(packString) + randomString

    val levelsData = LevelsManager.getAllRatedLevels()
    val levelsString = levelsData.joinToString(",") {
        "${it.first},${it.second}"
    }
    val finalLevelsString = randomString + compressString(levelsString) + randomString

    return "$saveData;$gameVersion;$binaryVersion;$finalLevelsString;$finalPackString"
}

context(_: ApplicationData)
suspend fun backupAccountNew(call: RoutingCall): String {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userInfo = call.principal<GJUserPrincipal>()!!
    if (userInfo.accountId == null) {
        throw GJError(-5)
    }

    val saveData = assertGJNonNull(formParameters["saveData"])
    val saveMaxSize = 2 shl 25 // 64 MiB
    if (saveData.length > saveMaxSize) {
        throw GJError(-1)
    }

    AccountsManager.backupSaveData(userInfo.accountId, saveData)

    return "1"
}

fun checkModStatus(call: RoutingCall): String {
    val userInfo = call.principal<GJUserPrincipal>()!!
    if (userInfo.permissions <= 0) {
        throw GJError(-1)
    }

    return min(userInfo.permissions, 2).toString()
}

context(applicationData: ApplicationData)
fun Application.configureAccounts() {
    routing {
        post("/accounts/backupGJAccount.php") {
            call.respondText(backupAccount(call))
        }
        post("/accounts/syncGJAccount.php") {
            call.respondText(syncAccount(call))
        }

        rateLimit(RateLimitName("db")) {
            post("/accounts/loginGJAccount.php") {
                call.respondText(loginAccount(call))
            }
            post("/accounts/registerGJAccount.php") {
                call.respondText(registerAccount(call))
            }
        }

        post("/getAccountURL.php") {
            val serverUrl = applicationData.generalConfig.serverUrl
            if (serverUrl == null) {
                call.application.log.warn("getAccountURL.php: missing server url")
                throw GJError(-6)
            }

            call.respondText(serverUrl)
        }

        authenticate("base") {
            post("/requestUserAccess.php") {
                call.respondText(checkModStatus(call))
            }
            post("/database/accounts/syncGJAccountNew.php") {
                call.respondText(syncAccountNew(call))
            }
            post("/database/accounts/backupGJAccountNew.php") {
                call.respondText(backupAccountNew(call))
            }
        }
    }
}
