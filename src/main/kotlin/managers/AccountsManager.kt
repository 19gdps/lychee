package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiMinimalAccount
import dev.xyze.lychee.api.models.ApiMinimalAccountPair
import dev.xyze.lychee.api.models.Paginated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jooq.impl.DSL
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Actions
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import kotlin.io.encoding.Base64
import kotlin.io.path.deleteIfExists
import kotlin.io.path.fileSize
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.time.toKotlinInstant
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

    context(application: ApplicationData)
    suspend fun checkAccountLimit(ip: InetAddress): Int {
        val inet = Inet.inet(ip)
        val targetTime = OffsetDateTime.now().minusHours(24)

        return application.dsl.selectCount()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.LAST_IP.eq(inet))
            .and(Accounts.ACCOUNTS.REGISTRATION.ge(targetTime))
            .awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun registerAccount(username: String, password: String, email: String, ip: InetAddress): Int {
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

        if (!this.checkForAccount()) {
            this.promoteAccount(registeredId, 3)
        }

        application.analyticsRegistry?.counter("user.stats", "type", "account_register")?.increment()

        return registeredId
    }

    context(_: ApplicationData)
    suspend fun checkAccountDetails(username: String, password: String, email: String): RegistrationResult {
        val passCheck = checkPassword(password)
        if (passCheck != RegistrationResult.SUCCESS) {
            return passCheck
        }

        val nameCheck = checkUsername(username)
        if (nameCheck != RegistrationResult.SUCCESS) {
            return nameCheck
        }

        val emailCheck = checkEmail(email)
        if (emailCheck != RegistrationResult.SUCCESS) {
            return emailCheck
        }

        return RegistrationResult.SUCCESS
    }

    context(application: ApplicationData)
    private suspend fun checkEmail(email: String): RegistrationResult {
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

    context(application: ApplicationData)
    suspend fun checkUsername(userName: String): RegistrationResult {
        if (userName.length < 3) {
            return RegistrationResult.USERNAME_TOO_SHORT
        }

        val validUsername = userName.all { c ->
            c.isLetterOrDigit() || c == ' '
        }

        if (userName.length > 20 || !validUsername || userName.isBlank()) {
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

    context(application: ApplicationData)
    suspend fun searchAccounts(query: String, page: Int, count: Int, byRecent: Boolean): Paginated<ApiMinimalAccount> {
        val possibleId = query.toIntOrNull()
        val searchQuery = if (possibleId != null)
            Accounts.ACCOUNTS.NAME.startsWith(query)
                .or(Accounts.ACCOUNTS.ACCOUNT_ID.eq(possibleId))
            else Accounts.ACCOUNTS.NAME.startsWith(query)

        val total = application.dsl.selectCount()
            .from(Accounts.ACCOUNTS)
            .where(searchQuery)
            .awaitSingle()
            .value1()

        val offset = page * count

        val order = if (byRecent) Accounts.ACCOUNTS.REGISTRATION.desc()
            else DSL.length(Accounts.ACCOUNTS.NAME)
        val data = application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID, Accounts.ACCOUNTS.NAME, Accounts.ACCOUNTS.USER_ID, Accounts.ACCOUNTS.REGISTRATION)
            .from(Accounts.ACCOUNTS)
            .where(searchQuery)
            .orderBy(DSL.case_()
                .`when`(Accounts.ACCOUNTS.ACCOUNT_ID.eq(possibleId), DSL.inline(0))
                .otherwise(DSL.inline(1)), order)
            .offset(offset)
            .limit(count)
            .map {
                ApiMinimalAccount(
                    username = it.value2()!!,
                    id = it.value1()!!,
                    userId = it.value3(),
                    created = it.value4()!!.toInstant().toKotlinInstant()
                )
            }

        return Paginated(data, total)
    }

    /**
     * Determines if an account exists for a given userId
     * 
     * @return the accountId of the user, or null if none found
     */
    context(application: ApplicationData)
    suspend fun accountForUser(userId: Int): Int? {
        return application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.USER_ID.eq(userId))
            .awaitFirstOrNull()?.getValue(Accounts.ACCOUNTS.ACCOUNT_ID)
    }

    context(application: ApplicationData)
    suspend fun userForAccount(accountId: Int): Int? {
        return application.dsl.select(Accounts.ACCOUNTS.USER_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull()?.getValue(Accounts.ACCOUNTS.USER_ID)
    }

    context(application: ApplicationData)
    private suspend fun updateBackupFilename(accountId: Int, filename: String) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.BACKUP_FILENAME, filename)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    private suspend fun getBackupFilename(accountId: Int): String? {
        return application.dsl.select(Accounts.ACCOUNTS.BACKUP_FILENAME)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitFirstOrNull()?.value1()
    }

    context(application: ApplicationData)
    private suspend fun deleteBackupData(filename: String) {
        val savePath = application.saveDirectory.resolve(filename).normalize()

        if (!savePath.startsWith(application.saveDirectory)) {
            throw IllegalStateException("deleteBackupData: attempted to traverse outside of saveDirectory with filename=$filename")
        }

        withContext(Dispatchers.IO) {
            savePath.deleteIfExists()
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    context(application: ApplicationData)
    private suspend fun saveDataToFile(saveData: String): String {
        val uuid = Uuid.generateV7()
        val filename = uuid.toString()

        val savePath = application.saveDirectory.resolve(filename)

        withContext(Dispatchers.IO) {
            savePath.toFile().writeText(saveData)
        }

        return filename
    }

    context(_: ApplicationData)
    suspend fun backupSaveData(accountId: Int, saveData: String) {
        val currentBackup = this.getBackupFilename(accountId)
        val newFilename = this.saveDataToFile(saveData)
        this.updateBackupFilename(accountId, newFilename)

        if (currentBackup != null) {
            this.deleteBackupData(currentBackup)
        }
    }

    context(application: ApplicationData)
    suspend fun getSaveData(accountId: Int): String? {
        val filename = this.getBackupFilename(accountId) ?: return null
        val savePath = application.saveDirectory.resolve(filename).normalize()

        if (!savePath.startsWith(application.saveDirectory)) {
            throw IllegalStateException("getSaveData: attempted to traverse outside of saveDirectory with filename=$filename")
        }

        if (!savePath.isRegularFile()) {
            return null
        }

        return withContext(Dispatchers.IO) {
            savePath.readText()
        }
    }

    context(application: ApplicationData)
    fun getSaveFileSize(filename: String): Long? {
        val savePath = application.saveDirectory.resolve(filename).normalize()
        if (!savePath.startsWith(application.saveDirectory)) {
            throw IllegalStateException("getSaveFileSize: attempted to traverse outside of saveDirectory with filename=$filename")
        }

        if (!savePath.isRegularFile()) {
            return null
        }

        return savePath.fileSize()
    }

    context(application: ApplicationData)
    suspend fun updateAccountUser(accountId: Int, userId: Int) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.USER_ID, userId)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun checkForAccount(): Boolean {
        return application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(Accounts.ACCOUNTS)
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun promoteAccount(accountId: Int, level: Int) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.PERMISSION_LEVEL, level)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun getAccountDetails(accountId: Int): AccountDetails? {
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

    context(application: ApplicationData)
    suspend fun updateAccountName(accountId: Int, accountName: String) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.NAME, accountName)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    fun getAccountsForEmail(email: String): List<ApiMinimalAccountPair> {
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

    context(application: ApplicationData)
    suspend fun checkUnverifiedAccountsForEmail(email: String): Boolean {
        return application.dsl.select(DSL.exists(DSL.selectOne()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.EMAIL.eq(email)
                .and(Accounts.ACCOUNTS.ACTIVATED.isFalse))))
            .awaitSingle().value1()
    }

    private fun genEmailToken(email: String): String {
        val randomBytes = ByteArray(32)
        SecureRandom.getInstanceStrong().nextBytes(randomBytes)

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(randomBytes)
        val encodedData = digest.digest(email.toByteArray())

        return Base64.UrlSafe.encode(encodedData)
    }

    context(application: ApplicationData)
    suspend fun beginDeletion(accountId: Int): String {
        val token = genEmailToken(accountId.toString())

        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.DELETION_KEY, token)
            .set(Accounts.ACCOUNTS.DELETION_REQUESTED, DSL.currentOffsetDateTime())
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()

        return token
    }

    context(application: ApplicationData)
    suspend fun checkDeletionToken(token: String): Int? {
        val exp = OffsetDateTime.now().minusMinutes(15)

        return application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.DELETION_KEY.eq(token))
            .and(Accounts.ACCOUNTS.DELETION_REQUESTED.ge(exp))
            .awaitFirstOrNull()?.value1()
    }

    context(application: ApplicationData)
    suspend fun checkDeletionTime(accountId: Int): Boolean {
        val exp = OffsetDateTime.now().minusMinutes(15)

        // if exists a not expired token, then return false
        return !application.dsl.select(DSL.exists(DSL.selectOne()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId)
            .and(Accounts.ACCOUNTS.DELETION_REQUESTED.ge(exp)))))
            .awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun clearDeletionToken(accountId: Int) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.DELETION_REQUESTED)
            .setNull(Accounts.ACCOUNTS.DELETION_KEY)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun beginReset(email: String, verification: Boolean): String {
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

    context(application: ApplicationData)
    suspend fun checkResetTime(email: String, verification: Boolean): Boolean {
        val exp = OffsetDateTime.now().minusMinutes(15)

        val checkColumn = if (verification) Accounts.ACCOUNTS.ACTIVATION_TIME else Accounts.ACCOUNTS.RESET_TIME

        // if exists a not expired token, then return false
        return !application.dsl.select(DSL.exists(DSL.selectOne()
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.EMAIL.eq(email)
                .and(checkColumn.ge(exp)))))
            .awaitSingle().value1()
    }

    context(application: ApplicationData)
    fun checkResetToken(token: String, verification: Boolean): List<ApiMinimalAccountPair> {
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

    context(application: ApplicationData)
    suspend fun clearResetToken(accountId: Int) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.RESET_TIME)
            .setNull(Accounts.ACCOUNTS.RESET_KEY)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun verifyAccount(accountId: Int, verified: Boolean = true) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_KEY)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_TIME)
            .set(Accounts.ACCOUNTS.ACTIVATED, verified)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun verifyAccountEmail(accountId: Int) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.EMAIL_VERIFIED, true)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun verifyToken(token: String) {
        application.dsl.update(Accounts.ACCOUNTS)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_KEY)
            .setNull(Accounts.ACCOUNTS.ACTIVATION_TIME)
            .set(Accounts.ACCOUNTS.ACTIVATED, true)
            .set(Accounts.ACCOUNTS.EMAIL_VERIFIED, true)
            .where(Accounts.ACCOUNTS.ACTIVATION_KEY.eq(token))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun getExtraAccountInfo(accountId: Int): Triple<String, Boolean, Long?> {
        val info = application.dsl.select(Accounts.ACCOUNTS.EMAIL, Accounts.ACCOUNTS.EMAIL_VERIFIED, Accounts.ACCOUNTS.BACKUP_FILENAME)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()

        val backupFilename = info.value3()
        val size = if (backupFilename != null) {
            getSaveFileSize(backupFilename)
        } else null

        return Triple(
            info.value1()!!,
            info.value2()!!,
            size
        )
    }

    context(application: ApplicationData)
    suspend fun queueDeletion(accountId: Int) {
        application.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.DELETION_QUEUED, DSL.currentOffsetDateTime())
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
            .awaitSingle()
    }

    context(applicationData: ApplicationData)
    suspend fun deleteAccount(accountId: Int, userId: Int?) {
        applicationData.withTransactionContext {
            val application = contextOf<ApplicationData>()

            // revoke user account tie before deleting user
            application.dsl.deleteFrom(Accounts.ACCOUNTS)
                .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(accountId))
                .awaitSingle()

            application.dsl.update(Actions.ACTIONS)
                .setNull(Actions.ACTIONS.BY_ACCOUNT)
                .setNull(Actions.ACTIONS.IP)
                .where(Actions.ACTIONS.BY_ACCOUNT.eq(accountId))
                .awaitSingle()

            if (userId != null) {
                UsersManager.deleteUser(userId)
            }
        }
    }

    context(application: ApplicationData)
    suspend fun processAccountDeletions() {
        val toDelete = application.dsl.select(Accounts.ACCOUNTS.ACCOUNT_ID, Accounts.ACCOUNTS.USER_ID)
            .from(Accounts.ACCOUNTS)
            .where(Accounts.ACCOUNTS.DELETION_QUEUED.le(DSL.currentOffsetDateTime().sub(14)))

        toDelete.forEach {
            val accountId = it.value1()
            val userId = it.value2()

            if (accountId != null) {
                deleteAccount(accountId, userId)
            }
        }
    }
}
