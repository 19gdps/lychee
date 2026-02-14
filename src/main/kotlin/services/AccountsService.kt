package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Users
import org.jooq.lychee.tables.Sessions
import org.jooq.lychee.tables.Tokens
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.keygen.KeyGenerators
import java.security.MessageDigest
import java.nio.file.Path
import org.jooq.impl.DSL.*
import org.jooq.postgres.extensions.types.Inet
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.net.InetAddress
import kotlin.io.path.*
import java.time.temporal.ChronoUnit
import java.time.Instant
import java.util.Base64
import kotlin.text.trim
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private fun generateGJP2(password: String): String {
    val md = MessageDigest.getInstance("SHA-1")
    val salted = password + "mI29fmAnxgTs"
    val bytes = salted.toByteArray(Charsets.UTF_8)

    md.update(bytes, 0, bytes.size)
    return md.digest().toHexString()
}

class AccountsService(val database: DatabaseManager, val saveBaseDir: Path) {
    val argon2Encoder: Argon2PasswordEncoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8()
    val bcryptEncoder = BCryptPasswordEncoder()

    data class AccountPair(val accountId: Int, val userId: Int?)

    suspend fun registerAccount(username: String, password: String, email: String): Int? {
        val encodedPassword = argon2Encoder.encode(password)

        val gjp2 = generateGJP2(password)
        val encodedGJP2 = argon2Encoder.encode(gjp2)

        return withContext(Dispatchers.IO) {
            database.dsl
                .insertInto(
                    Accounts.ACCOUNTS,
                    Accounts.ACCOUNTS.NAME,
                    Accounts.ACCOUNTS.PASSWORD,
                    Accounts.ACCOUNTS.GJP2,
                    Accounts.ACCOUNTS.EMAIL
                )
                .values(username, encodedPassword, encodedGJP2, email)
                .returningResult(Accounts.ACCOUNTS.ACCOUNT_ID)
                .fetchOne(Accounts.ACCOUNTS.ACCOUNT_ID)
        }
    }

    suspend fun checkAccountDetails(username: String, password: String, email: String): Int {
        val passCheck = checkPassword(password)
        if (passCheck < 0) {
            return passCheck
        }

        val nameCheck = checkUsername(username)
        if (nameCheck < 0) {
            return nameCheck
        }

        val emailCheck = checkEmail(email)
        if (emailCheck < 0) {
            return emailCheck
        }

        return 0
    }

    private suspend fun checkEmail(email: String): Int {
        // email validation is weird and it doesn't really matter
        if (!email.contains('@') || !email.contains('.')) {
            return -6
        }

        val emailExists = withContext(Dispatchers.IO) {
            database.dsl.fetchExists(
                database.dsl.selectOne().from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.EMAIL.eq(email)))
        }
        if (emailExists) {
            return -3
        }

        return 0
    }

    private fun checkPassword(password: String): Int {
        if (password.length < 6) {
            return -8
        }

        val validPassword = password.all { c ->
            c.isLetterOrDigit() || "-_@.".contains(c)
        }
        if (password.length > 20 || !validPassword) {
            return -5
        }

        return 1
    }

    private suspend fun checkUsername(userName: String): Int {
        if (userName.length < 3) {
            return -9
        }

        val validUsername = userName.all { c ->
            c.isLetterOrDigit() || c == ' '
        }
        if (userName.length > 20 || !validUsername) {
            return -4
        }

        val usernameExists = withContext(Dispatchers.IO) {
            database.dsl.fetchExists(
                database.dsl.selectOne().from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.NAME.eq(userName)))
        }
        if (usernameExists) {
            return -2
        }

        return 1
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

    /**
     * Determines if an account exists for a given userId
     * 
     * @return the accountId of the user, or null if none found
     */
    suspend fun accountForUser(userId: Int): Int? {
        return withContext(Dispatchers.IO) {
            database.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID)
                .from(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.USER_ID.eq(userId))
                .fetchOne()?.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)
        }
    }

    suspend fun userForAccount(accountId: Int): Int? {
        return withContext(Dispatchers.IO) {
            database.dsl.select(Accounts.ACCOUNTS.USER_ID)
                .from(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .fetchOne()?.getValue(Accounts.ACCOUNTS.USER_ID)
        }
    }

    private suspend fun updateBackupFilename(accountId: Int, filename: String) {
        withContext(Dispatchers.IO) {
            database.dsl.update(Accounts.ACCOUNTS)
                .set(Accounts.ACCOUNTS.BACKUP_FILENAME, filename)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .execute()
        }
    }

    private suspend fun getBackupFilename(accountId: Int): String? {
        return withContext(Dispatchers.IO) {
            database.dsl.select(Accounts.ACCOUNTS.BACKUP_FILENAME)
                .from(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .fetchOne()?.value1()
        }
    }

    private suspend fun deleteBackupData(filename: String) {
        val savePath = saveBaseDir.resolve(filename)
        savePath.deleteIfExists()
    }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun saveDataToFile(saveData: String): String {
        val uuid = Uuid.generateV7()
        val filename = uuid.toString()

        val savePath = saveBaseDir.resolve(filename)

        withContext(Dispatchers.IO) {
            savePath.toFile().writeText(saveData)
        }

        return filename
    }

    suspend fun backupSaveData(accountId: Int, saveData: String) {
        val currentBackup = this.getBackupFilename(accountId)
        val newFilename = this.saveDataToFile(saveData)
        this.updateBackupFilename(accountId, newFilename)

        if (currentBackup != null) {
            this.deleteBackupData(currentBackup)
        }
    }

    suspend fun getSaveData(accountId: Int): String? {
        val filename = this.getBackupFilename(accountId) ?: return null
        val savePath = saveBaseDir.resolve(filename)

        return withContext(Dispatchers.IO) {
            savePath.readText()
        }
    }

    suspend fun updateAccountUser(accountId: Int, userId: Int) {
        withContext(Dispatchers.IO) {
            database.dsl.update(Accounts.ACCOUNTS)
                .set(Accounts.ACCOUNTS.USER_ID, userId)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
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

    suspend fun checkForOwner(): Boolean {
        return withContext(Dispatchers.IO) {
            database.dsl.fetchExists(
                database.dsl.selectOne()
                    .from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.PERMISSION_LEVEL.eq(3))
            )
        }
    }

    suspend fun promoteAccount(accountId: Int, level: Int) {
        withContext(Dispatchers.IO) {
            database.dsl.update(Accounts.ACCOUNTS)
                .set(Accounts.ACCOUNTS.PERMISSION_LEVEL, level)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .execute()
        }
    }
}
