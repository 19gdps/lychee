package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import org.jooq.impl.DSL
import org.jooq.lychee.tables.Accounts
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

object AccountsManager {
    data class AccountDetails(val accountId: Int, val username: String, val userId: Int?)

    suspend fun registerAccount(username: String, password: String, email: String, application: ApplicationData): Int {
        val (encodedPassword, encodedGJP2) = AuthManager.encodePassword(password)

        return application.dsl
            .insertInto(
                Accounts.ACCOUNTS,
                Accounts.ACCOUNTS.NAME,
                Accounts.ACCOUNTS.PASSWORD,
                Accounts.ACCOUNTS.GJP2,
                Accounts.ACCOUNTS.EMAIL
            )
            .values(username, encodedPassword, encodedGJP2, email)
            .returningResult(Accounts.ACCOUNTS.ACCOUNT_ID)
            .awaitSingle().value1()!!
    }

    suspend fun checkAccountDetails(username: String, password: String, email: String, application: ApplicationData): Int {
        val passCheck = checkPassword(password)
        if (passCheck < 0) {
            return passCheck
        }

        val nameCheck = checkUsername(username, application)
        if (nameCheck < 0) {
            return nameCheck
        }

        val emailCheck = checkEmail(email, application)
        if (emailCheck < 0) {
            return emailCheck
        }

        return 0
    }

    private suspend fun checkEmail(email: String, application: ApplicationData): Int {
        // email validation is weird and it doesn't really matter
        if (!email.contains('@') || !email.contains('.')) {
            return -6
        }

        val emailExists = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.EMAIL.eq(email))
            )
        ).awaitSingle().value1()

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

    private suspend fun checkUsername(userName: String, application: ApplicationData): Int {
        if (userName.length < 3) {
            return -9
        }

        val validUsername = userName.all { c ->
            c.isLetterOrDigit() || c == ' '
        }
        if (userName.length > 20 || !validUsername) {
            return -4
        }

        val usernameExists = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne().from(Accounts.ACCOUNTS)
                    .where(Accounts.ACCOUNTS.NAME.eq(userName))
            )
        ).awaitSingle().value1()

        if (usernameExists) {
            return -2
        }

        return 1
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
            Accounts.ACCOUNTS.USER_ID
        )
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull() ?: return null

        return AccountDetails(
            accountId = info.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!,
            username = info.getValue(Accounts.ACCOUNTS.NAME)!!,
            userId = info.getValue(Accounts.ACCOUNTS.USER_ID)
        )
    }
}