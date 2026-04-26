package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiDevice
import dev.xyze.lychee.gd.GJSalt
import dev.xyze.lychee.gd.gjHashWithSalt
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.impl.DSL.currentOffsetDateTime
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.AuthAttempts
import org.jooq.lychee.tables.Sessions
import org.jooq.lychee.tables.Tokens
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.keygen.KeyGenerators
import java.net.InetAddress
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlin.time.toKotlinInstant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

data class AccountPair(val accountId: Int, val userId: Int?, val permissionLevel: Int)

data class TokenAccountPair(
    val accountId: Int,
    val userId: Int?,
    val permissionLevel: Int,
    @OptIn(ExperimentalUuidApi::class) val deviceId: Uuid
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

    suspend fun checkAccountActivated(accountId: Int, application: ApplicationData): Boolean {
        return application.dsl.select(Accounts.ACCOUNTS.ACTIVATED)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle().value1() ?: true
    }

    suspend fun checkLoginLimited(ip: InetAddress, userName: String, password: String, application: ApplicationData): AccountLoginResult {
        if (this.recentAttemptCount(ip, userName, application) >= 5) {
            return AccountLoginResult.Limited
        }

        val account = this.checkLogin(userName, password, application)
        if (account == null) {
            this.insertLoginAttempt(ip, userName, false, application)
            return AccountLoginResult.Failed
        }

        this.insertLoginAttempt(ip, userName, true, application)

        if (!this.checkAccountActivated(account.accountId, application)) {
            return AccountLoginResult.Disabled
        }

        return AccountLoginResult.Success(account)
    }

    suspend fun checkGJP2Limited(ip: InetAddress, userName: String, password: String, application: ApplicationData): AccountLoginResult {
        if (this.recentAttemptCount(ip, userName, application) >= 5) {
            return AccountLoginResult.Limited
        }

        val accountId = application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.NAME.eq(userName))
            .awaitSingle().value1()
        if (accountId == null) {
            this.insertLoginAttempt(ip, userName, false, application)
            return AccountLoginResult.Failed
        }

        val account = this.checkGJP2(accountId, password, application)
        if (account == null) {
            this.insertLoginAttempt(ip, userName, false, application)
            return AccountLoginResult.Failed
        }

        this.insertLoginAttempt(ip, userName, true, application)
        return AccountLoginResult.Success(account)
    }

    suspend fun insertLoginAttempt(ip: InetAddress, userName: String, successful: Boolean, application: ApplicationData) {
        val inet = Inet.inet(ip)

        application.dsl.insertInto(AuthAttempts.AUTH_ATTEMPTS, AuthAttempts.AUTH_ATTEMPTS.IP, AuthAttempts.AUTH_ATTEMPTS.USERNAME, AuthAttempts.AUTH_ATTEMPTS.SUCCESSFUL)
            .values(inet, userName, successful)
            .awaitSingle()
    }

    suspend fun recentAttemptCount(ip: InetAddress, userName: String, application: ApplicationData): Int {
        val inet = Inet.inet(ip)
        val targetTime = OffsetDateTime.now().minusHours(1)

        return application.dsl.selectCount()
            .from(AuthAttempts.AUTH_ATTEMPTS)
            .where(AuthAttempts.AUTH_ATTEMPTS.IP.eq(inet)
                .or(AuthAttempts.AUTH_ATTEMPTS.USERNAME.eq(userName)))
            .and(AuthAttempts.AUTH_ATTEMPTS.TIMESTAMP.greaterThan(targetTime))
            .and(AuthAttempts.AUTH_ATTEMPTS.SUCCESSFUL.eq(false))
            .awaitSingle().value1()
    }

    suspend fun checkGJP2(accountId: Int, gjp2: String, application: ApplicationData): AccountPair? {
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

    suspend fun changeAccountPassword(accountId: Int, password: String, application: ApplicationData) {
        val encodedPassword = argon2Encoder.encode(password)

        val gjp2 = gjHashWithSalt(password, GJSalt.GJP2)
        val encodedGJP2 = argon2Encoder.encode(gjp2)

        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.PASSWORD, encodedPassword)
            .set(Accounts.ACCOUNTS.GJP2, encodedGJP2)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    suspend fun checkLogin(userName: String, password: String, application: ApplicationData): AccountPair? {
        val userData = application.dsl.select(
            Accounts.ACCOUNTS.ACCOUNT_ID,
            Accounts.ACCOUNTS.USER_ID,
            Accounts.ACCOUNTS.PASSWORD,
            Accounts.ACCOUNTS.PERMISSION_LEVEL
        ).from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.NAME.eq(userName))
            .awaitFirstOrNull() ?: return null

        val encodedPassword = userData.get(Accounts.ACCOUNTS.PASSWORD)!!
        val (matches, shouldUpgrade) = checkPasswordSafe(password, encodedPassword)
        if (!matches) {
            return null
        }

        val accountId = userData.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!
        if (shouldUpgrade) {
            changeAccountPassword(accountId, password, application)
        }

        return AccountPair(
            accountId,
            userData.getValue(Accounts.ACCOUNTS.USER_ID),
            userData.getValue(Accounts.ACCOUNTS.USER_ID)!!
        )
    }

    suspend fun createToken(accountId: Int, ip: InetAddress, application: ApplicationData): String {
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
    @OptIn(ExperimentalUuidApi::class)
    suspend fun checkToken(token: String, application: ApplicationData): TokenAccountPair? {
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

    suspend fun clearToken(token: String, application: ApplicationData) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.KEY.eq(token))
            .awaitSingle()
    }

    @OptIn(ExperimentalUuidApi::class)
    suspend fun clearDevice(token: Uuid, application: ApplicationData) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.TOKEN_ID.eq(token.toJavaUuid()))
            .awaitSingle()
    }

    suspend fun clearAllTokens(accountId: Int, application: ApplicationData) {
        application.dsl.deleteFrom(Tokens.TOKENS)
            .where(Tokens.TOKENS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    @OptIn(ExperimentalUuidApi::class)
    fun getDevices(accountId: Int, application: ApplicationData): List<ApiDevice> {
        return application.dsl.select(
            Tokens.TOKENS.TOKEN_ID, Tokens.TOKENS.ORIGIN_IP,
            Tokens.TOKENS.CREATION, Tokens.TOKENS.ORIGIN_DEVICE
        ).from(Tokens.TOKENS).where(Tokens.TOKENS.ACCOUNT_ID.eq(accountId)).map {
            ApiDevice(
                id = it.get(Tokens.TOKENS.TOKEN_ID)!!.toKotlinUuid(),
                originIp = it.get(Tokens.TOKENS.ORIGIN_IP)!!.address().hostAddress,
                created = it.get(Tokens.TOKENS.CREATION)!!.toInstant().toKotlinInstant(),
                device = it.get(Tokens.TOKENS.ORIGIN_DEVICE)
            )
        }
    }

    suspend fun checkSession(accountId: Int, ip: InetAddress, application: ApplicationData): AccountPair? {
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

    suspend fun createSession(accountId: Int, ip: InetAddress, application: ApplicationData) {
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

    suspend fun assignGJP2Token(accountId: Int, application: ApplicationData): String {
        val newPassword = generateRandomGDPassword()
        val gjp2 = gjHashWithSalt(newPassword, GJSalt.GJP2)

        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.LEGACY_TOKEN, newPassword)
            .set(Accounts.ACCOUNTS.LEGACY_GJP2, gjp2)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()

        return newPassword
    }

    suspend fun removeAllDevices(accountId: Int, application: ApplicationData) {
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
}