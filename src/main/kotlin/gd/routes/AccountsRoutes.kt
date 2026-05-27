package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.format.GJEncoderOptions
import dev.xyze.lychee.format.encodeToGJFormat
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.zip.Deflater
import kotlin.io.encoding.Base64
import kotlin.math.min

suspend fun registerAccountInner(userName: String, password: String, email: String, ip: InetAddress, applicationData: ApplicationData): Int {
    if (AccountsManager.checkAccountLimit(ip, applicationData) > 1) {
        throw GJError(-1)
    }

    val filteredUsername = WordFilter.filterAndCheck(userName) ?: throw GJError(-2)

    val detailsCheck = AccountsManager.checkAccountDetails(filteredUsername, password, email, applicationData)
    if (detailsCheck != RegistrationResult.SUCCESS) {
        throw GJError(detailsCheck.gjError)
    }

    val accountId = AccountsManager.registerAccount(filteredUsername, password, email, ip, applicationData)

    if (applicationData.generalConfig.accountVerification) {
        val token = AccountsManager.beginReset(email, true, applicationData)
        EmailManager.sendAccountVerificationEmail(email, token, applicationData)
    } else {
        AccountsManager.verifyAccount(accountId, true, applicationData)
    }

    return 1
}

suspend fun registerAccount(call: RoutingCall, applicationData: ApplicationData): String {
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

    return registerAccountInner(userName, password, email, clientIp, applicationData).toString()
}

suspend fun loginAccount(
    call: RoutingCall,
    application: ApplicationData,
): String {
    // udid=%s&userName=%s&password=%s&secret=
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv3899gc9") {
        throw InvalidGJRequestException()
    }

    val userName = assertGJNonNull(formParameters["userName"])
    val udid = formParameters["udid"]

    // we want to do the rest of validation first
    val hasLoginInfo = formParameters.contains("password") || formParameters.contains("gjp2")
    if (!hasLoginInfo) {
        throw InvalidGJRequestException()
    }

    // block the wine udid (old 1.9 bug)
    val deviceUser = if (udid.isNullOrEmpty() || udid == "S15210001000") null
        else UsersManager.getUser(udid, userName, application)!!

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

     val loginResult = if (formParameters.contains("password")) {
        val password = formParameters["password"]!!
        AuthManager.checkLoginLimited(clientIp, userName, password, application)
    } else {
        val gjp2 = formParameters["gjp2"]!!
        AuthManager.checkGJP2Limited(clientIp, userName, gjp2, application)
    }

    val (accountId, userId) = when (loginResult) {
        is AuthManager.AccountLoginResult.Success -> loginResult.account
        is AuthManager.AccountLoginResult.Limited -> throw GJError(-12)
        is AuthManager.AccountLoginResult.Disabled -> throw GJError(-12)
        else -> throw GJError(-11)
    }

    if (userId != null && deviceUser == null) {
        return "$accountId,$userId"
    }

    // there should never be a case in which getUser returns a linked account, as those users have their device id cleared
    if (deviceUser?.accountId != null && accountId != deviceUser.accountId) {
        call.application.log.warn("loginAccount: getUser returned a user with an already linked account")
        throw GJError(-10)
    }

    if (deviceUser == null) {
        // create a new user and assign
        val newUser = UsersManager.createUser(null, userName, application)
        AccountsManager.updateAccountUser(accountId, newUser.userId, application)

        return "$accountId,${newUser.userId}"
    }

    if (userId == null) {
        AccountsManager.updateAccountUser(accountId, deviceUser.userId, application)
        UsersManager.clearUserDevice(deviceUser.userId, application)
        return "$accountId,${deviceUser.userId}"
    }

    if (deviceUser.userId != userId) {
        UsersManager.mergeUser(deviceUser.userId, userId, application)
    }

    // update user's name to reflect account name, if they don't match
    if (deviceUser.userName != userName) {
        UsersManager.updateUsername(userId, userName, application)
    }

    return "$accountId,$userId"
}

suspend fun backupAccount(call: RoutingCall, applicationData: ApplicationData): String {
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

    val loginResult = AuthManager.checkLoginLimited(clientIp, userName, password, applicationData)
    val (accountId, _) = when (loginResult) {
        is AuthManager.AccountLoginResult.Success -> loginResult.account
        is AuthManager.AccountLoginResult.Limited -> throw GJError(-5)
        else -> throw GJError(-2)
    }

    val saveData = assertGJNonNull(formParameters["saveData"])
    val saveMaxSize = 2 shl 25 // 64 MiB
    if (saveData.length > saveMaxSize) {
        throw GJError(-1)
    }

    AccountsManager.backupSaveData(accountId, saveData, applicationData)

    return "1"
}

suspend fun syncAccount(call: RoutingCall, applicationData: ApplicationData): String {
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

    val loginResult = AuthManager.checkLoginLimited(clientIp, userName, password, applicationData)
    val (accountId, _) = when (loginResult) {
        is AuthManager.AccountLoginResult.Success -> loginResult.account
        is AuthManager.AccountLoginResult.Limited -> throw GJError(-5)
        else -> throw GJError(-2)
    }

    return AccountsManager.getSaveData(accountId, applicationData)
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
suspend fun syncAccountNew(call: RoutingCall, applicationData: ApplicationData): String {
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

    val saveData = AccountsManager.getSaveData(userInfo.accountId, applicationData)
        ?: throw GJError(-1)

    // for some reason the "random string" appears to always be valid base64 data?
    val randomString = "NkYqMmtOZTM4aDJEYiFK"

    val verifyData = LevelsManager.getAllMapPacks(applicationData)
    val packString = verifyData.items.joinToString("|") {
        encodeToGJFormat(
            GJMapPack.fromApiPack(it),
            GJEncoderOptions(additionalEscapes = listOf("|", "#"))
        )
    }

    val finalPackString = randomString + compressString(packString) + randomString

    val levelsData = LevelsManager.getAllRatedLevels(applicationData)
    val levelsString = levelsData.joinToString(",") {
        "${it.first},${it.second}"
    }
    val finalLevelsString = randomString + compressString(levelsString) + randomString

    return "$saveData;$gameVersion;$binaryVersion;$finalLevelsString;$finalPackString"
}

suspend fun backupAccountNew(call: RoutingCall, applicationData: ApplicationData): String {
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

    AccountsManager.backupSaveData(userInfo.accountId, saveData, applicationData)

    return "1"
}

fun checkModStatus(call: RoutingCall, applicationData: ApplicationData): String {
    val userInfo = call.principal<GJUserPrincipal>()!!
    if (userInfo.permissions <= 0) {
        throw GJError(-1)
    }

    return min(userInfo.permissions, 2).toString()
}

fun Application.configureAccounts(application: ApplicationData) {
    routing {
        post("/accounts/backupGJAccount.php") {
            call.respondText(backupAccount(call, application))
        }
        post("/accounts/syncGJAccount.php") {
            call.respondText(syncAccount(call, application))
        }
        post("/accounts/loginGJAccount.php") {
            call.respondText(loginAccount(call, application))
        }
        post("/accounts/registerGJAccount.php") {
            call.respondText(registerAccount(call, application))
        }

        post("/getAccountURL.php") {
            call.respondText(assertGJNonNull(application.generalConfig.serverUrl))
        }

        authenticate("base") {
            post("/requestUserAccess.php") {
                call.respondText(checkModStatus(call, application))
            }
            post("/database/accounts/syncGJAccountNew.php") {
                call.respondText(syncAccountNew(call, application))
            }
            post("/database/accounts/backupGJAccountNew.php") {
                call.respondText(backupAccountNew(call, application))
            }
        }
    }
}
