package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jooq.impl.DSL
import org.jooq.lychee.tables.Accounts
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.time.OffsetDateTime
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

object AccountsManager {
    data class AccountDetails(val accountId: Int, val username: String, val userId: Int?, val permissionLevel: Int)

    @Serializable
    enum class RegistrationResult(val gjError: Int) {
        SUCCESS(1),

        GENERIC(-1),
        USERNAME_TAKEN(-2),
        EMAIL_TAKEN(-3),
        USERNAME_TOO_LONG(-4),
        INVALID_PASSWORD(-5),
        INVALID_EMAIL(-6),
        PASSWORD_TOO_SHORT(-8),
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
}