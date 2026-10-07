package dev.xyze.lychee

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.CommentsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.impl.DSL
import org.jooq.lychee.enums.ActionTypes
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.tables.Accounts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.InetAddress
import java.nio.file.Path


@Testcontainers
class AccountDeletionTest {
    @Container
    val dbContainer = PostgreSQLContainer("postgres:18-alpine")

    @field:TempDir
    lateinit var saveDir: Path

    lateinit var applicationData: ApplicationData

    @BeforeEach
    fun testSetup() {
        applicationData = ApplicationData(
                dbContainer.jdbcUrl,
                dbContainer.username,
                dbContainer.password,
                saveDirectory = saveDir,
                levelsDirectory = saveDir,
            )

        (LoggerFactory.getILoggerFactory() as LoggerContext)
            .getLogger("org.jooq")
            .level = Level.DEBUG
    }

    context(_: ApplicationData)
    private suspend fun uploadTestLevel(userId: Int) = LevelsManager.uploadLevel(
        info = LevelsManager.UploadLevelData(
            name = "hi",
            description = "hi",
            version = 1,
            length = 1,
            audioTrack = 1,
            gameVersion = 1,
            auto = false,
            password = 0,
            original = 0,
            twoPlayer = false,
            songId = 0,
            objectCount = 1,
            replayString = "",
            capacityString = null,
            uploadIp = InetAddress.getLoopbackAddress()
        ),
        accountId = null,
        authorId = userId,
        dataFilename = "hi",
        levelHash = "hi",
        reupload = false,
    )

    @Test
    suspend fun `user deletion`() = context(applicationData) {
        val testUser = UsersManager.createUser(null, "test")
        val systemAccount = UsersManager.getSystemUser()

        val testLevel = uploadTestLevel(testUser.userId)
        val testComment = CommentsManager.uploadComment(testLevel, testUser.userId, "hi", 0, InetAddress.getLoopbackAddress())

        UsersManager.deleteUser(testUser.userId)

        assertNull(UsersManager.getUserInfo(testUser.userId))

        assertEquals(systemAccount.userId, LevelsManager.getLevelCreator(testLevel))
        assertEquals(systemAccount.userId, CommentsManager.getCommentAuthor(testLevel, testComment))
    }

    @Test
    suspend fun `account deletion`() = context(applicationData) {
        val testUser = UsersManager.createUser(null, "test")

        val testAccount = AccountsManager.registerAccount("test", "test", "test@test.com", InetAddress.getLoopbackAddress())
        AccountsManager.updateAccountUser(testAccount, testUser.userId)

        val systemAccount = UsersManager.getSystemUser()

        val testLevel = uploadTestLevel(testUser.userId)
        val testComment = CommentsManager.uploadComment(testLevel, testUser.userId, "hi", 0, InetAddress.getLoopbackAddress())

        AccountsManager.deleteAccount(testAccount, testUser.userId)

        assertNull(UsersManager.getUserInfo(testUser.userId))
        assertNull(AccountsManager.getAccountDetails(testAccount))

        assertEquals(systemAccount.userId, LevelsManager.getLevelCreator(testLevel))
        assertEquals(systemAccount.userId, CommentsManager.getCommentAuthor(testLevel, testComment))
    }

    @Test
    suspend fun `removing useless data`() = context(applicationData) {
        val testUser = UsersManager.createUser(null, "test")

        val testAccount = AccountsManager.registerAccount("test", "test", "test@test.com", InetAddress.getLoopbackAddress())
        AccountsManager.updateAccountUser(testAccount, testUser.userId)

        UsersManager.createBan(testUser.userId, BanTypes.COMMENT, null)
        UsersManager.updateScore(testUser.userId, UsersManager.UserStats(
            stars = 10,
            demons = 10,
            icon = 10,
            color1 = 10,
            color2 = 10,
            iconType = 10,
            coins = 10,
            special = 10,
            gameVersion = 10,
            ip = InetAddress.getLoopbackAddress(),
        ))

        val systemAccount = UsersManager.getSystemUser()

        AccountsManager.deleteAccount(testAccount, testUser.userId)

        assertNull(UsersManager.getUserInfo(testUser.userId))
        assertNull(AccountsManager.getAccountDetails(testAccount))

        assertTrue(UsersManager.getUserBans(systemAccount.userId).isEmpty())
        assertTrue(UsersManager.getUserGains(systemAccount.userId).isEmpty())
        assertEquals(0, UsersManager.getUserInfo(systemAccount.userId)?.stars)
    }

    @Test
    suspend fun `actions anonymization`() = context(applicationData) {
        val testUser = UsersManager.createUser(null, "test")
        val testUser2 = UsersManager.createUser(null, "test2")

        val testAccount = AccountsManager.registerAccount("test", "test", "test@test.com", InetAddress.getLoopbackAddress())
        AccountsManager.updateAccountUser(testAccount, testUser.userId)

        ActionsManager.insertPackEdit(
            ActionsManager.ActionsUserIdentifier(
                accountId = testAccount
            ),
            -1,
            ActionsManager.MapPackEditData(),
            ActionsManager.MapPackEditData()
        )

        ActionsManager.insertCommentDelete(
            ActionsManager.ActionsUserIdentifier(
                userId = testUser.userId,
                ip = InetAddress.getLoopbackAddress(),
            ),
            -1,
        )

        ActionsManager.insertAccountDelete(
            ActionsManager.ActionsUserIdentifier(
                userId = testUser2.userId,
            ),
            -1,
        )

        AccountsManager.deleteAccount(testAccount, testUser.userId)

        assertNull(UsersManager.getUserInfo(testUser.userId))
        assertNull(AccountsManager.getAccountDetails(testAccount))

        val packEditAction = ActionsManager.listActions(
            ActionsManager.ActionsSearchParams(
                limit = 5,
                page = 0,
                types = listOf(ActionTypes.PACK_EDIT)
            )
        ).items.first()

        assertNull(packEditAction.userId)
        assertNull(packEditAction.accountId)
        assertNull(packEditAction.ip)

        val commentDeleteAction = ActionsManager.listActions(
            ActionsManager.ActionsSearchParams(
                limit = 5,
                page = 0,
                types = listOf(ActionTypes.COMMENT_DELETE)
            )
        ).items.first()

        assertNull(commentDeleteAction.userId)
        assertNull(commentDeleteAction.accountId)
        assertNull(commentDeleteAction.ip)

        val accountDeleteAction = ActionsManager.listActions(
            ActionsManager.ActionsSearchParams(
                limit = 5,
                page = 0,
                types = listOf(ActionTypes.ACCOUNT_DELETE)
            )
        ).items.first()

        assertNotNull(accountDeleteAction.userId)
    }

    @Test
    suspend fun `cron job`() = context(applicationData) {
        val testUser = UsersManager.createUser(null, "test")
        val testAccount = AccountsManager.registerAccount("test", "test", "test@test.com", InetAddress.getLoopbackAddress())
        AccountsManager.updateAccountUser(testAccount, testUser.userId)

        val testUser2 = UsersManager.createUser(null, "test2")
        val testAccount2 = AccountsManager.registerAccount("test2", "test", "test2@test.com", InetAddress.getLoopbackAddress())
        AccountsManager.updateAccountUser(testAccount2, testUser2.userId)

        val testUser3 = UsersManager.createUser(null, "test3")
        val testAccount3 = AccountsManager.registerAccount("test3", "test", "test3@test.com", InetAddress.getLoopbackAddress())
        AccountsManager.updateAccountUser(testAccount3, testUser3.userId)

        applicationData.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.DELETION_QUEUED, DSL.currentOffsetDateTime().minus(30))
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(testAccount))
            .awaitSingle()

        applicationData.dsl.update(Accounts.ACCOUNTS)
            .set(Accounts.ACCOUNTS.DELETION_QUEUED, DSL.currentOffsetDateTime().minus(1))
            .where(Accounts.ACCOUNTS.ACCOUNT_ID.eq(testAccount2))
            .awaitSingle()

        AccountsManager.processAccountDeletions()

        assertNull(AccountsManager.getAccountDetails(testAccount))
        assertNotNull(AccountsManager.getAccountDetails(testAccount2))
        assertNotNull(AccountsManager.getAccountDetails(testAccount3))

        assertNull(UsersManager.getUserInfo(testUser.userId))
        assertNotNull(UsersManager.getUserInfo(testUser2.userId))
        assertNotNull(UsersManager.getUserInfo(testUser3.userId))
    }
}
