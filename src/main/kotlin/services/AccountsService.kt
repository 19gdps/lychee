package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Accounts
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class AccountsService(val authService: AuthService, val database: DatabaseManager, val saveBaseDir: Path) {
    data class AccountPair(val accountId: Int, val userId: Int?)
    data class AccountDetails(val accountId: Int, val username: String, val userId: Int?)

    suspend fun registerAccount(username: String, password: String, email: String): Int? {
        val (encodedPassword, encodedGJP2) = authService.encodePassword(password)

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

    suspend fun getAccountDetails(accountId: Int): AccountDetails? {
        val info = withContext(Dispatchers.IO) {
            database.dsl.select(
                Accounts.ACCOUNTS.ACCOUNT_ID, Accounts.ACCOUNTS.NAME,
                Accounts.ACCOUNTS.USER_ID
            )
                .from(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .fetchOne()
        } ?: return null

        return AccountDetails(
            accountId = info.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)!!,
            username = info.getValue(Accounts.ACCOUNTS.NAME)!!,
            userId = info.getValue(Accounts.ACCOUNTS.USER_ID)
        )
    }
}
