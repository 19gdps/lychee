package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiMinimalAccountPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jooq.impl.DSL
import org.jooq.lychee.tables.Accounts
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.security.MessageDigest
import java.time.OffsetDateTime
import kotlin.io.encoding.Base64
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText
import kotlin.random.Random
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

object AccountsManager {
    data class AccountDetails(val accountId: Int, val username: String, val userId: Int?, val permissionLevel: Int)

    @Serializable
    enum class RegistrationResult(val gjError: Int) {
        @SerialName("success")
        SUCCESS(1),

        @SerialName("generic")
        GENERIC(-1),
        @SerialName("username_taken")
        USERNAME_TAKEN(-2),
        @SerialName("email_taken")
        EMAIL_TAKEN(-3),
        @SerialName("username_too_long")
        USERNAME_TOO_LONG(-4),
        @SerialName("invalid_password")
        INVALID_PASSWORD(-5),
        @SerialName("invalid_email")
        INVALID_EMAIL(-6),
        @SerialName("password_too_short")
        PASSWORD_TOO_SHORT(-8),
        @SerialName("username_too_short")
        USERNAME_TOO_SHORT(-9),
    }

    suspend fun checkAccountLimit(ip: InetAddress, application: ApplicationData): Int {
        val inet = Inet.inet(ip)
        val targetTime = OffsetDateTime.now().minusHours(24)

        return application.dsl.selectCount()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.LAST_IP.eq(inet))
            .and(Accounts.ACCOUNTS.REGISTRATION.ge(targetTime))
            .awaitSingle().value1()
    }

    suspend fun registerAccount(username: String, password: String, email: String, ip: InetAddress, application: ApplicationData): Int {
        val (encodedPassword, encodedGJP2) = AuthManager.encodePassword(password)
        val inet = Inet.inet(ip)

        val registeredId = application.dsl
            .insertInto(
                Accounts.ACCOUNTS,
                Accounts.ACCOUNTS.NAME,
                Accounts.ACCOUNTS.PASSWORD,
                Accounts.ACCOUNTS.GJP2,
                Accounts.ACCOUNTS.EMAIL,
                Accounts.ACCOUNTS.LAST_IP
            )
            .values(username, encodedPassword, encodedGJP2, email, inet)
            .returningResult(Accounts.ACCOUNTS.ACCOUNT_ID)
            .awaitSingle().value1()!!

        if (!checkForOwner(application)) {
            promoteAccount(registeredId, 3, application)
        }

        return registeredId
    }

    suspend fun checkAccountDetails(username: String, password: String, email: String, application: ApplicationData): RegistrationResult {
        val passCheck = checkPassword(password)
        if (passCheck != RegistrationResult.SUCCESS) {
            return passCheck
        }

        val nameCheck = checkUsername(username, application)
        if (nameCheck != RegistrationResult.SUCCESS) {
            return nameCheck
        }

        val emailCheck = checkEmail(email, application)
        if (emailCheck != RegistrationResult.SUCCESS) {
            return emailCheck
        }

        return RegistrationResult.SUCCESS
    }

    private suspend fun checkEmail(email: String, application: ApplicationData): RegistrationResult {
        // email validation is weird and it doesn't really matter
        if (!email.contains('@') || !email.contains('.')) {
            return RegistrationResult.INVALID_EMAIL
        }

        val emailExists = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.EMAIL.eq(email))
            )
        ).awaitSingle().value1()

        if (emailExists) {
            return RegistrationResult.EMAIL_TAKEN
        }

        return RegistrationResult.SUCCESS
    }

    fun checkPassword(password: String): RegistrationResult {
        if (password.length < 6) {
            return RegistrationResult.PASSWORD_TOO_SHORT
        }

        val validPassword = password.all { c ->
            c.isLetterOrDigit() || "-_ ".contains(c)
        }
        if (password.length > 20 || !validPassword) {
            return RegistrationResult.INVALID_PASSWORD
        }

        return RegistrationResult.SUCCESS
    }

    suspend fun checkUsername(userName: String, application: ApplicationData): RegistrationResult {
        if (userName.length < 3) {
            return RegistrationResult.USERNAME_TOO_SHORT
        }

        val validUsername = userName.all { c ->
            c.isLetterOrDigit() || c == ' '
        }
        if (userName.length > 20 || !validUsername) {
            return RegistrationResult.USERNAME_TOO_LONG
        }

        val usernameExists = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.NAME.eq(userName))
            )
        ).awaitSingle().value1()

        if (usernameExists) {
            return RegistrationResult.USERNAME_TAKEN
        }

        return RegistrationResult.SUCCESS
    }

    /**
     * Determines if an account exists for a given userId
     * 
     * @return the accountId of the user, or null if none found
     */
    suspend fun accountForUser(userId: Int, application: ApplicationData): Int? {
        return application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.USER_ID.eq(userId))
            .awaitFirstOrNull()?.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)
    }

    suspend fun userForAccount(accountId: Int, application: ApplicationData): Int? {
        return application.dsl.select(Accounts.ACCOUNTS.USER_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull()?.getValue(Accounts.ACCOUNTS.USER_ID)
    }

    private suspend fun updateBackupFilename(accountId: Int, filename: String, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.BACKUP_FILENAME, filename)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    private suspend fun getBackupFilename(accountId: Int, application: ApplicationData): String? {
        return application.dsl.select(Accounts.ACCOUNTS.BACKUP_FILENAME)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull()?.value1()
    }

    private suspend fun deleteBackupData(filename: String, application: ApplicationData) {
        val savePath = application.saveDirectory.resolve(filename)

        withContext(Dispatchers.IO) {
            savePath.deleteIfExists()
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun saveDataToFile(saveData: String, application: ApplicationData): String {
        val uuid = Uuid.generateV7()
        val filename = uuid.toString()

        val savePath = application.saveDirectory.resolve(filename)

        withContext(Dispatchers.IO) {
            savePath.toFile().writeText(saveData)
        }

        return filename
    }

    suspend fun backupSaveData(accountId: Int, saveData: String, application: ApplicationData) {
        val currentBackup = this.getBackupFilename(accountId, application)
        val newFilename = this.saveDataToFile(saveData, application)
        this.updateBackupFilename(accountId, newFilename, application)

        if (currentBackup != null) {
            this.deleteBackupData(currentBackup, application)
        }
    }

    suspend fun getSaveData(accountId: Int, application: ApplicationData): String? {
        val filename = this.getBackupFilename(accountId, application) ?: return null
        val savePath = application.saveDirectory.resolve(filename)

        return withContext(Dispatchers.IO) {
            savePath.readText()
        }
    }

    suspend fun updateAccountUser(accountId: Int, userId: Int, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.USER_ID, userId)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    suspend fun checkForOwner(application: ApplicationData): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.PERMISSION_LEVEL.eq(3))
            )
        ).awaitSingle().value1()
    }

    suspend fun promoteAccount(accountId: Int, level: Int, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.PERMISSION_LEVEL, level)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    suspend fun getAccountDetails(accountId: Int, application: ApplicationData): AccountDetails? {
        val info = application.dsl.select(
            Accounts.ACCOUNTS.ACCOUNT_ID, Accounts.ACCOUNTS.NAME,
            Accounts.ACCOUNTS.USER_ID, Accounts.ACCOUNTS.PERMISSION_LEVEL,
        )
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull() ?: return null

        return AccountDetails(
            accountId = info.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!,
            username = info.getValue(Accounts.ACCOUNTS.NAME)!!,
            userId = info.getValue(Accounts.ACCOUNTS.USER_ID),
            permissionLevel = info.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL)!!,
        )
    }

    suspend fun updateAccountName(accountId: Int, accountName: String, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.NAME, accountName)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    fun getAccountsForEmail(email: String, application: ApplicationData): List<ApiMinimalAccountPair> {
        return application.dsl.select(Accounts.ACCOUNTS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.EMAIL.eq(email))
            .map {
                ApiMinimalAccountPair(
                    it.value1()!!,
                    it.value2()!!,
                )
            }
    }

    suspend fun checkUnverifiedAccountsForEmail(email: String, application: ApplicationData): Boolean {
        return application.dsl.select(DSL.exists(DSL.selectOne()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.EMAIL.eq(email)
                .and(Accounts.ACCOUNTS.ACTIVATED.isFalse))))
            .awaitSingle().value1()
    }

    private fun genEmailToken(email: String): String {
        val tokenData = Random.nextBytes(32) + email.toByteArray()
        val encodedData = MessageDigest.getInstance("SHA-256").digest(tokenData)

        return Base64.UrlSafe.encode(encodedData)
    }

    suspend fun beginReset(email: String, verification: Boolean, application: ApplicationData): String {
        val token = genEmailToken(email)

        val checkColumn = if (verification) Accounts.ACCOUNTS.ACTIVATION_TIME else Accounts.ACCOUNTS.RESET_TIME
        val keyColumn = if (verification) Accounts.ACCOUNTS.ACTIVATION_KEY else Accounts.ACCOUNTS.RESET_KEY

        application.dsl.update(Accounts.ACCOUNTS)
            .set(keyColumn, token)
            .set(checkColumn, DSL.currentOffsetDateTime())
            .where(Accounts.ACCOUNTS.EMAIL.eq(email))
            .awaitSingle()

        return token
    }

    suspend fun checkResetTime(email: String, verification: Boolean, application: ApplicationData): Boolean {
        val exp = OffsetDateTime.now().minusMinutes(15)

        val checkColumn = if (verification) Accounts.ACCOUNTS.ACTIVATION_TIME else Accounts.ACCOUNTS.RESET_TIME

        // if exists a not expired token, then return false
        return !application.dsl.select(DSL.exists(DSL.selectOne()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.EMAIL.eq(email)
                .and(checkColumn.ge(exp)))))
            .awaitSingle().value1()
    }

    fun checkResetToken(token: String, verification: Boolean, application: ApplicationData): List<ApiMinimalAccountPair> {
        val exp = OffsetDateTime.now().minusMinutes(15)

        val checkColumn = if (verification) Accounts.ACCOUNTS.ACTIVATION_TIME else Accounts.ACCOUNTS.RESET_TIME
        val keyColumn = if (verification) Accounts.ACCOUNTS.ACTIVATION_KEY else Accounts.ACCOUNTS.RESET_KEY

        return application.dsl.select(Accounts.ACCOUNTS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(keyColumn.eq(token))
            .and(checkColumn.ge(exp))
            .map {
                ApiMinimalAccountPair(
                    it.value1()!!,
                    it.value2()!!,
                )
            }
    }

    suspend fun clearResetToken(accountId: Int, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.RESET_TIME)
            .setNull(Accounts.ACCOUNTS.RESET_KEY)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    suspend fun verifyAccount(accountId: Int, verified: Boolean = true, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_KEY)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_TIME)
            .set(Accounts.ACCOUNTS.ACTIVATED, verified)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    suspend fun verifyToken(token: String, application: ApplicationData) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_KEY)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_TIME)
            .set(Accounts.ACCOUNTS.ACTIVATED, true)
            .where(Accounts.ACCOUNTS.ACTIVATION_KEY.eq(token))
            .awaitSingle()
    }
}