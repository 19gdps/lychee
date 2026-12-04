package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiDevice
import dev.xyze.lychee.gd.GJSalt
import dev.xyze.lychee.gd.gjHashWithSalt
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jooq.impl.DSL
import org.jooq.impl.DSL.currentOffsetDateTime
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.AuthAttempts
import org.jooq.lychee.tables.Sessions
import org.jooq.lychee.tables.Tokens
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import org.jooq.types.DayToSecond
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.keygen.KeyGenerators
import java.net.InetAddress
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlin.time.toKotlinInstant
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

data class AccountPair(val accountId: Int, val userId: Int?, val permissionLevel: Int)

data class TokenAccountPair(
    val accountId: Int,
    val userId: Int?,
    val permissionLevel: Int,
    val deviceId: Uuid
)

fun generateRandomGDPassword(): String {
    // space is allowed in passwords, but may be confusing when people are copying
    val dictionary = ('a' .. 'z') + ('A' .. 'Z') + ('0' .. '9') + "-_"
    val length = 18
    return buildString(length) {
        repeat(length) {
            append(dictionary.random())
        }
    }
}

object AuthManager {
    val argon2Encoder: Argon2PasswordEncoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8()
    val bcryptEncoder = BCryptPasswordEncoder()

    fun encodePassword(password: String): Pair<String, String> {
        val encodedPassword = argon2Encoder.encode(password)!!

        val gjp2 = gjHashWithSalt(password, GJSalt.GJP2)
        val encodedGJP2 = argon2Encoder.encode(gjp2)!!

        return Pair(encodedPassword, encodedGJP2)
    }

    private fun checkPasswordSafe(password: String, encodedPassword: String): Pair<Boolean, Boolean> {
        val trimmed = encodedPassword.trim()

        val (encoder, shouldUpgrade) = if (trimmed.startsWith("$2y"))
            Pair(bcryptEncoder, true) else Pair(argon2Encoder, false)

        return try {
            Pair(encoder.matches(password, trimmed), shouldUpgrade)
        } catch (_: IllegalArgumentException) {
            Pair(false, shouldUpgrade)
        }
    }

    sealed class AccountLoginResult {
        data class Success(val account: AccountPair) : AccountLoginResult()
        object Limited : AccountLoginResult()
        object Failed : AccountLoginResult()
        object Disabled : AccountLoginResult()
    }

    context(application: ApplicationData)
    suspend fun checkAccountActivated(accountId: Int): Boolean {
        return application.dsl.select(Accounts.ACCOUNTS.ACTIVATED)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle().value1() ?: true
    }

    context(_: ApplicationData)
    suspend fun checkLoginLimited(ip: InetAddress, userName: String, password: String): AccountLoginResult {
        if (this.recentAttemptCount(ip, userName) >= 5) {
            return AccountLoginResult.Limited
        }

        if (this.recentAttemptCount(ip, userName, true) >= 50) {
            return AccountLoginResult.Limited
        }

        val account = this.checkLogin(userName, password)
        if (account == null) {
            this.insertLoginAttempt(ip, userName, false)
            return AccountLoginResult.Failed
        }

        this.insertLoginAttempt(ip, userName, true)

        if (!this.checkAccountActivated(account.accountId)) {
            return AccountLoginResult.Disabled
        }

        return AccountLoginResult.Success(account)
    }

    context(application: ApplicationData)
    suspend fun checkGJP2Limited(ip: InetAddress, userName: String, password: String): AccountLoginResult {
        if (this.recentAttemptCount(ip, userName) >= 5) {
            return AccountLoginResult.Limited
        }

        if (this.recentAttemptCount(ip, userName, true) >= 50) {
            return AccountLoginResult.Limited
        }

        val accountId = application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.NAME.eq(userName))
            .awaitFirstOrNull()?.value1()
        if (accountId == null) {
            this.insertLoginAttempt(ip, userName, false)
            return AccountLoginResult.Failed
        }

        val account = this.checkGJP2(accountId, password)
        if (account == null) {
            this.insertLoginAttempt(ip, userName, false)
            return AccountLoginResult.Failed
        }

        this.insertLoginAttempt(ip, userName, true)
        return AccountLoginResult.Success(account)
    }

    context(application: ApplicationData)
    suspend fun insertLoginAttempt(ip: InetAddress, userName: String, successful: Boolean) {
        val inet = Inet.inet(ip)

        application.dsl.insertInto(AuthAttempts.AUTH_ATTEMPTS, AuthAttempts.AUTH_ATTEMPTS.IP, AuthAttempts.AUTH_ATTEMPTS.USERNAME, AuthAttempts.AUTH_ATTEMPTS.SUCCESSFUL)
            .values(inet, userName, successful)
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun recentAttemptCount(ip: InetAddress, userName: String, dailyInterval: Boolean = false): Int {
        val inet = Inet.inet(ip)
        val interval = if (dailyInterval)
            DayToSecond(1, 0, 0, 0)
        else DayToSecond(0, 0, 5, 0)

        return application.dsl.selectCount()
            .from(AuthAttempts.AUTH_ATTEMPTS)
            .where(AuthAttempts.AUTH_ATTEMPTS.IP.eq(inet)
                .or(AuthAttempts.AUTH_ATTEMPTS.USERNAME.eq(userName)))
            .and(AuthAttempts.AUTH_ATTEMPTS.TIMESTAMP.greaterThan(currentOffsetDateTime().minus(interval)))
            .and(AuthAttempts.AUTH_ATTEMPTS.SUCCESSFUL.eq(DSL.inline(false)))
            .awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun checkGJP2(accountId: Int, gjp2: String): AccountPair? {
        val userData = application.dsl.select(
            Accounts.ACCOUNTS.ACCOUNT_ID,
            Accounts.ACCOUNTS.USER_ID,
            Accounts.ACCOUNTS.LEGACY_GJP2,
            Accounts.ACCOUNTS.PERMISSION_LEVEL
        ).from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull() ?: return null

        val encodedPassword = userData.get(Accounts.ACCOUNTS.LEGACY_GJP2)
            ?: return null

        if (encodedPassword != gjp2) {
            return null
        }

        val accountId = userData.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!
        return AccountPair(
            accountId,
            userData.getValue(Accounts.ACCOUNTS.USER_ID),
            userData.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL)!!
        )
    }

    context(application: ApplicationData)
    suspend fun changeAccountPassword(accountId: Int, password: String) {
        val encodedPassword = argon2Encoder.encode(password)

        val gjp2 = gjHashWithSalt(password, GJSalt.GJP2)
        val encodedGJP2 = argon2Encoder.encode(gjp2)

        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.PASSWORD, encodedPassword)
            .set(Accounts.ACCOUNTS.GJP2, encodedGJP2)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun checkLogin(userName: String, password: String): AccountPair? {
        val userData = application.dsl.select(
            Accounts.ACCOUNTS.ACCOUNT_ID,
            Accounts.ACCOUNTS.USER_ID,
            Accounts.ACCOUNTS.PASSWORD,
            Accounts.ACCOUNTS.PERMISSION_LEVEL,
            Accounts.ACCOUNTS.DELETION_QUEUED,
        ).from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.NAME.eq(userName))
            .awaitFirstOrNull() ?: return null

        val encodedPassword = userData.get(Accounts.ACCOUNTS.PASSWORD)!!
        val (matches, shouldUpgrade) = checkPasswordSafe(password, encodedPassword)
        if (!matches) {
            return null
        }

        val accountId = userData.get(Accounts.ACCOUNTS.ACCOUNT_ID)!!
        if (shouldUpgrade) {
            changeAccountPassword(accountId, password)
        }

        if (userData.get(Accounts.ACCOUNTS.DELETION_QUEUED) != null) {
            application.dsl.update(Accounts.ACCOUNTS)
                .setNull(Accounts.ACCOUNTS.DELETION_QUEUED)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .awaitSingle()
        }

        return AccountPair(
            accountId,
            userData.get(Accounts.ACCOUNTS.USER_ID),
            userData.get(Accounts.ACCOUNTS.PERMISSION_LEVEL)!!
        )
    }

    context(application: ApplicationData)
    suspend fun createToken(accountId: Int, ip: InetAddress): String {
        val tokenGenerator = KeyGenerators.secureRandom(32)
        val tokenBytes = tokenGenerator.generateKey()

        val token = Base64.getUrlEncoder().encodeToString(tokenBytes)
        val inet = Inet.inet(ip)

        application.dsl.insertInto(Tokens.TOKENS,
            Tokens.TOKENS.KEY,
            Tokens.TOKENS.ACCOUNT_ID,
            Tokens.TOKENS.ORIGIN_IP
        )
            .values(token, accountId, inet)
            .awaitSingle()

        return token
    }

    /**
     * Checks if a token is linked to an account.
     *
     * @return Pair of (accountId, userId) if account was found, otherwise null.
     */
    context(application: ApplicationData)
    suspend fun checkToken(token: String): TokenAccountPair? {
        return application.dsl.select(
            Tokens.TOKENS.ACCOUNT_ID, Accounts.ACCOUNTS.USER_ID,
            Accounts.ACCOUNTS.PERMISSION_LEVEL, Tokens.TOKENS.TOKEN_ID
        )
            .from(Tokens.TOKENS)
            .join(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.ACCOUNT_ID.eq(Tokens.TOKENS.ACCOUNT_ID))
            .where(Tokens.TOKENS.KEY.eq(token))
            .awaitFirstOrNull()
                ?.run {
                    TokenAccountPair(
                        value1()!!, value2(),
                        value3()!!,value4()!!.toKotlinUuid()
                    )
                }
    }

    context(application: ApplicationData)
    suspend fun clearToken(token: String) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.KEY.eq(token))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun clearDevice(token: Uuid) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.TOKEN_ID.eq(token.toJavaUuid()))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun clearAllTokens(accountId: Int) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    fun getDevices(accountId: Int): List<ApiDevice> {
        return application.dsl.select(
            Tokens.TOKENS.TOKEN_ID, Tokens.TOKENS.ORIGIN_IP,
            Tokens.TOKENS.CREATION, Tokens.TOKENS.ORIGIN_DEVICE
        )
            .from(Tokens.TOKENS)
            .where(Tokens.TOKENS.ACCOUNT_ID.eq(accountId))
            .orderBy(Tokens.TOKENS.CREATION.desc())
            .map {
                ApiDevice(
                    id = it.get(Tokens.TOKENS.TOKEN_ID)!!.toKotlinUuid(),
                    originIp = it.get(Tokens.TOKENS.ORIGIN_IP)!!.address().hostAddress,
                    created = it.get(Tokens.TOKENS.CREATION)!!.toInstant().toKotlinInstant(),
                    device = it.get(Tokens.TOKENS.ORIGIN_DEVICE)
                )
            }
    }

    context(application: ApplicationData)
    suspend fun checkSession(accountId: Int, ip: InetAddress): AccountPair? {
        val inet = Inet.inet(ip)

        val sessionData = application.dsl.select(
            Sessions.SESSIONS.CREATION, Users.USERS.USER_ID, Accounts.ACCOUNTS.PERMISSION_LEVEL
        ).from(Sessions.SESSIONS)
            .join(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.ACCOUNT_ID.eq(Sessions.SESSIONS.ACCOUNT_ID))
            .leftOuterJoin(Users.USERS)
            .on(Users.USERS.USER_ID.eq(Accounts.ACCOUNTS.USER_ID))
            .where(Sessions.SESSIONS.ACCOUNT_ID.eq(accountId))
            .and(Sessions.SESSIONS.IP.eq(inet))
            .awaitFirstOrNull() ?: return null

        val session = sessionData.value1() ?: return null

        if (ChronoUnit.DAYS.between(session.toInstant(), Instant.now()) > 7L) {
            // clear old session
            application.dsl.deleteFrom(Sessions.SESSIONS)
                .where(Sessions.SESSIONS.ACCOUNT_ID.eq(accountId))
                .and(Sessions.SESSIONS.IP.eq(inet))
                .awaitSingle()
            return null
        }

        return AccountPair(accountId, sessionData.value2(), sessionData.value3()!!)
    }

    context(application: ApplicationData)
    suspend fun createSession(accountId: Int, ip: InetAddress) {
        application.dsl.insertInto(Sessions.SESSIONS,
            Sessions.SESSIONS.ACCOUNT_ID,
            Sessions.SESSIONS.IP
        )
            .values(accountId, Inet.inet(ip))
            .onConflict()
            .doUpdate()
            .set(Sessions.SESSIONS.CREATION, currentOffsetDateTime())
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun assignGJP2Token(accountId: Int): String {
        val newPassword = generateRandomGDPassword()
        val gjp2 = gjHashWithSalt(newPassword, GJSalt.GJP2)

        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.LEGACY_TOKEN, newPassword)
            .set(Accounts.ACCOUNTS.LEGACY_GJP2, gjp2)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()

        return newPassword
    }

    context(application: ApplicationData)
    suspend fun checkGJP2Token(accountId: Int): Boolean {
        return application.dsl.select(DSL.exists(DSL.selectOne()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .and(Accounts.ACCOUNTS.LEGACY_GJP2.isNotNull)
            .and(Accounts.ACCOUNTS.LEGACY_TOKEN.isNotNull)
        )).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun removeAllDevices(accountId: Int) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()

        application.dsl.deleteFrom(Sessions.SESSIONS)
            .where(Sessions.SESSIONS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()

        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.LEGACY_TOKEN)
            .setNull(Accounts.ACCOUNTS.LEGACY_GJP2)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun clearAuthAttempts(accountId: Int) {
        // kinda hacky, we want the user to be able to log in after this point
        val targetTime = OffsetDateTime.now().minusHours(1)
        val username = application.dsl.select(Accounts.ACCOUNTS.NAME)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle().value1() ?: return

        application.dsl.update(AuthAttempts.AUTH_ATTEMPTS)
            .set(AuthAttempts.AUTH_ATTEMPTS.SUCCESSFUL, true)
            .where(AuthAttempts.AUTH_ATTEMPTS.USERNAME.eq(username))
            .and(AuthAttempts.AUTH_ATTEMPTS.TIMESTAMP.ge(targetTime))
            .awaitSingle()
    }

    // we don't want the per domain ratelimit here, but only here
    private val webClient = HttpClient(CIO) {
        install(HttpRequestRetry)
        install(HttpTimeout)
    }

    private val captchaLogger = LoggerFactory.getLogger("dev.xyze.lychee.captcha")

    context(application: ApplicationData)
    suspend fun validateCaptcha(inputResponse: String, remoteIp: InetAddress?, expectedAction: String?): Boolean {
        val secretKey = application.generalConfig.turnstileSecret
                ?: return true

        if (inputResponse.isEmpty()) {
            captchaLogger.debug("Captcha rejected (action={}): Empty response token", expectedAction)
            return false
        }

        val idempotencyKey = Uuid.random()

        val response = webClient.submitForm("https://challenges.cloudflare.com/turnstile/v0/siteverify", parameters {
            append("secret", secretKey)
            append("response", inputResponse)

            if (remoteIp != null) {
                append("remoteip", remoteIp.hostAddress)
            }
            append("idempotency_key", idempotencyKey.toString())
        })

        if (!response.status.isSuccess()) {
            captchaLogger.warn("Captcha error: Failed to make request to Cloudflare: {}", response)
            return false
        }

        val responseBody = response.bodyAsText()
        val responseJson = Json.parseToJsonElement(responseBody).jsonObject
        if (responseJson["success"]?.jsonPrimitive?.booleanOrNull == false) {
            val errorCodes = responseJson["error-codes"]?.jsonArray
                ?.map { it.jsonPrimitive.content }

            val badErrorCodes = listOf(
                "missing-input-secret",
                "invalid-input-secret",
                "missing-input-response",
                "bad-request",
                "internal-error"
            )

            if (errorCodes != null && errorCodes.any { badErrorCodes.contains(it) }) {
                captchaLogger.warn("Captcha error: Received bad unsuccessful response from Cloudflare: {}", errorCodes.joinToString())
            }

            captchaLogger.debug(
                "Captcha rejected (action={}, ip={}): siteverify unsuccessful: {}",
                expectedAction, remoteIp?.hostAddress, responseBody
            )
            return false
        }

        val expUrl = Url(application.generalConfig.toolsPageUrl)
        val responseHostname = responseJson["hostname"]?.jsonPrimitive?.content
        if (responseHostname != expUrl.host) {
            captchaLogger.debug(
                "Captcha rejected (action={}): Expected hostname {} does not match actual {}",
                expectedAction, expUrl.host, responseHostname
            )
            return false
        }

        val responseAction = responseJson["action"]?.jsonPrimitive?.content
        if (responseAction != expectedAction) {
            captchaLogger.debug(
                "Captcha rejected (action={}): Action does not match actual {}",
                expectedAction, responseAction
            )
            return false
        }

        return true
    }
}