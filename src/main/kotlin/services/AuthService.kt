package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import dev.xyze.lychee.services.AccountsService.AccountPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.impl.DSL.currentOffsetDateTime
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Sessions
import org.jooq.lychee.tables.Tokens
import org.jooq.lychee.tables.Users
import org.jooq.postgres.extensions.types.Inet
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.keygen.KeyGenerators
import java.net.InetAddress
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64

private fun generateGJP2(password: String): String {
    val md = MessageDigest.getInstance("SHA-1")
    val salted = password + "mI29fmAnxgTs"
    val bytes = salted.toByteArray(Charsets.UTF_8)

    md.update(bytes, 0, bytes.size)
    return md.digest().toHexString()
}

class AuthService(val database: DatabaseManager) {
    val argon2Encoder: Argon2PasswordEncoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8()
    val bcryptEncoder = BCryptPasswordEncoder()

    fun encodePassword(password: String): Pair<String, String> {
        val encodedPassword = argon2Encoder.encode(password)!!

        val gjp2 = generateGJP2(password)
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

    suspend fun checkGJP2(accountId: Int, gjp2: String): AccountPair? {
        val userData = withContext(Dispatchers.IO) {
            database.dsl.select(
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Accounts.ACCOUNTS.USER_ID,
                Accounts.ACCOUNTS.GJP2
            ).from(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .fetchOne()
        } ?: return null

        val encodedPassword = userData.get(Accounts.ACCOUNTS.GJP2)
            ?: return null

        val (matches, _) = checkPasswordSafe(gjp2, encodedPassword)
        if (!matches) {
            return null
        }

        val accountId = userData.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!
        return AccountPair(
            accountId,
            userData.getValue(Accounts.ACCOUNTS.USER_ID)
        )
    }

    suspend fun upgradeAccountPassword(accountId: Int, password: String) {
        val encodedPassword = argon2Encoder.encode(password)

        val gjp2 = generateGJP2(password)
        val encodedGJP2 = argon2Encoder.encode(gjp2)

        withContext(Dispatchers.IO) {
            database.dsl.update(Accounts.ACCOUNTS)
                .set(Accounts.ACCOUNTS.PASSWORD, encodedPassword)
                .set(Accounts.ACCOUNTS.GJP2, encodedGJP2)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .execute()
        }
    }

    suspend fun checkLogin(userName: String, password: String): AccountPair? {
        val userData = withContext(Dispatchers.IO) {
            database.dsl.select(
                Accounts.ACCOUNTS.ACCOUNT_ID,
                Accounts.ACCOUNTS.USER_ID,
                Accounts.ACCOUNTS.PASSWORD
            ).from(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.NAME.eq(userName))
                .fetchOne()
        } ?: return null

        val encodedPassword = userData.get(Accounts.ACCOUNTS.PASSWORD)!!
        val (matches, shouldUpgrade) = checkPasswordSafe(password, encodedPassword)
        if (!matches) {
            return null
        }

        val accountId = userData.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!
        if (shouldUpgrade) {
            upgradeAccountPassword(accountId, password)
        }

        return AccountPair(
            accountId,
            userData.getValue(Accounts.ACCOUNTS.USER_ID)
        )
    }

    suspend fun createToken(accountId: Int, ip: String): String {
        val tokenGenerator = KeyGenerators.secureRandom(18)
        val tokenBytes = tokenGenerator.generateKey()

        val token = Base64.getUrlEncoder().encodeToString(tokenBytes)

        withContext(Dispatchers.IO) {
            database.dsl.insertInto(Tokens.TOKENS,
                Tokens.TOKENS.KEY,
                Tokens.TOKENS.ACCOUNT_ID,
                Tokens.TOKENS.ORIGIN_IP
            )
                .values(token, accountId, ip)
                .execute()
        }

        return token
    }

    /**
     * Checks if a token is linked to an account.
     *
     * @return Pair of (accountId, userId) if account was found, otherwise null.
     */
    suspend fun checkToken(token: String): AccountPair? {
        return withContext(Dispatchers.IO) {
            database.dsl.select(Tokens.TOKENS.ACCOUNT_ID, Accounts.ACCOUNTS.USER_ID)
                .from(Tokens.TOKENS)
                .join(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.ACCOUNT_ID.eq(Tokens.TOKENS.ACCOUNT_ID))
                .where(Tokens.TOKENS.KEY.eq(token))
                .fetchOne()?.run { AccountPair(value1()!!, value2()) }
        }
    }

    suspend fun clearToken(token: String) {
        withContext(Dispatchers.IO) {
            database.dsl.deleteFrom(Tokens.TOKENS)
                .where(Tokens.TOKENS.KEY.eq(token))
                .execute()
        }
    }

    suspend fun clearAllTokens(accountId: Int) {
        withContext(Dispatchers.IO) {
            database.dsl.deleteFrom(Tokens.TOKENS)
                .where(Tokens.TOKENS.ACCOUNT_ID.eq(accountId))
                .execute()
        }
    }

    suspend fun checkSession(accountId: Int, ip: InetAddress): Int? {
        val inet = Inet.inet(ip)

        val sessionData = withContext(Dispatchers.IO) {
            database.dsl.select(Sessions.SESSIONS.CREATION, Users.USERS.USER_ID).from(Sessions.SESSIONS)
                .join(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.ACCOUNT_ID.eq(Sessions.SESSIONS.ACCOUNT_ID))
                .leftOuterJoin(Users.USERS)
                .on(Users.USERS.USER_ID.eq(Accounts.ACCOUNTS.USER_ID))
                .where(Sessions.SESSIONS.ACCOUNT_ID.eq(accountId))
                .and(Sessions.SESSIONS.IP.eq(inet))
                .fetchOne()
        } ?: return null

        val session = sessionData.value1() ?: return null

        if (ChronoUnit.DAYS.between(session.toInstant(), Instant.now()) > 7L) {
            // clear old session
            withContext(Dispatchers.IO) {
                database.dsl.deleteFrom(Sessions.SESSIONS)
                    .where(Sessions.SESSIONS.ACCOUNT_ID.eq(accountId))
                    .and(Sessions.SESSIONS.IP.eq(inet))
                    .execute()
            }
            return null
        }

        return sessionData.value2()
    }

    suspend fun createSession(accountId: Int, ip: InetAddress) {
        withContext(Dispatchers.IO) {
            database.dsl.insertInto(Sessions.SESSIONS,
                Sessions.SESSIONS.ACCOUNT_ID,
                Sessions.SESSIONS.IP
            )
                .values(accountId, Inet.inet(ip))
                .onConflict()
                .doUpdate()
                .set(Sessions.SESSIONS.CREATION, currentOffsetDateTime())
                .execute()
        }
    }
}