package dev.xyze.lychee

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import dev.xyze.lychee.gd.routes.configureAccounts
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.formUrlEncode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jooq.lychee.enums.BanTypes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
import kotlin.test.assertContentEquals
import kotlin.test.assertNotEquals


@Testcontainers
class AccountLinkingTest {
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

    private fun testApplicationWithContext( block: suspend context(ApplicationData) ApplicationTestBuilder.() -> Unit) = testApplication {
        block.invoke(applicationData, this@testApplication)
    }

    @Test
    fun `normal linking`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val notExpUser = UsersManager.createUser("test-device2", "hi")

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUser = AccountsManager.userForAccount(accountId)
        assertNotNull(expUser)
        assertNotEquals(notExpUser.userId, expUser)

        assertEquals("$accountId,$expUser", response.bodyAsText())
    }

    @Test
    fun `linking with user move`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser(deviceId, userName)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())
    }

    @Test
    fun `linking with user move, capitalization differs`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser(deviceId, "TEST-NAME")
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to "TEST-NAME",
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())

        val userAfter = UsersManager.getUserFromID(expUserId)
        assertEquals(userName, userAfter?.userName)
    }

    @Test
    fun `linking with user move and rename`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser(deviceId, "invalid-name")
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())

        val userAfter = UsersManager.getUserFromID(expUserId)
        assertEquals(userName, userAfter?.userName)
    }

    @Test
    fun `linking with forced new user`() = testApplicationWithContext {
        val deviceId = "S15210001000"
        val userName = "test-name"
        val password = "test password"

        val notExpUser = UsersManager.getUser(deviceId, userName)
        assertNotNull(notExpUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUser = AccountsManager.userForAccount(accountId)
        assertNotNull(expUser)
        assertNotEquals(notExpUser.userId, expUser)
        assertEquals("$accountId,$expUser", response.bodyAsText())
    }

    @Test
    fun `linking with user merge`() = testApplicationWithContext {
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser("test-device", userName)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)
        AccountsManager.updateAccountUser(accountId, expUser.userId)
        UsersManager.clearUserDevice(expUser.userId)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to "test-device2",
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())
    }

    @Test
    fun `linking with user merge, post account rename`() = testApplicationWithContext {
        val userName = "test-name"
        val renameName = "test-name-2"

        val password = "test password"

        val expUser = UsersManager.getUser("test-device", userName)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)
        AccountsManager.updateAccountUser(accountId, expUser.userId)
        UsersManager.clearUserDevice(expUser.userId)

        AccountsManager.updateAccountName(accountId, renameName)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to "test-device",
                "username" to renameName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())

        val userAfter = UsersManager.getUserFromID(expUserId)
        assertEquals(renameName, userAfter?.userName)
    }

    @Test
    fun `linking merge with invalid device`() = testApplicationWithContext {
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser("test-device", userName)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)
        AccountsManager.updateAccountUser(accountId, expUser.userId)
        UsersManager.clearUserDevice(expUser.userId)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())
    }

    @Test
    fun `linking merge with invalid device, post account rename`() = testApplicationWithContext {
        val userName = "test-name"
        val renameName = "test-name-2"

        val password = "test password"

        val expUser = UsersManager.getUser("test-device", userName)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)
        AccountsManager.updateAccountUser(accountId, expUser.userId)
        UsersManager.clearUserDevice(expUser.userId)

        AccountsManager.updateAccountName(accountId, renameName)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "username" to renameName,
                "password" to password,
            ).formUrlEncode())
        }

        val expUserId = expUser.userId
        assertEquals("$accountId,$expUserId", response.bodyAsText())

        val userAfter = UsersManager.getUserFromID(expUserId)
        assertEquals(renameName, userAfter?.userName)
    }

    @Test
    fun `device id reuse after merge`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.createUser(deviceId, "hi")

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to userName,
                "password" to password,
            ).formUrlEncode())
        }
        assertEquals("$accountId,${expUser.userId}", response.bodyAsText())

        val newUser = UsersManager.createUser(deviceId, "hi")
        assertNotEquals(expUser.userId, newUser.userId)
    }

    @Test
    fun `skipping user creation on invalid login`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost())
        AccountsManager.verifyAccount(accountId, true)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication()

            configureAccounts()
        }

        val response = client.post("/accounts/loginGJAccount.php") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "secret" to "Wmfv3899gc9",
                "udid" to deviceId,
                "username" to userName,
                "password" to "incorrect password",
            ).formUrlEncode())
        }

        assertEquals("-11", response.bodyAsText())

        assertNull(UsersManager.getUser(deviceId, null))
    }

    @Test
    suspend fun `merge bans`() = context(applicationData) {
        val userName = "test-name"

        val baseUser = UsersManager.createUser("test-device", userName)
        val newUser = UsersManager.createUser("test-device-b", userName)

        UsersManager.createBan(baseUser.userId, BanTypes.COMMENT,"test 1")
        UsersManager.createBan(baseUser.userId, BanTypes.CREATOR,"test 2")
        UsersManager.createBan(newUser.userId, BanTypes.CREATOR,"test 3")
        UsersManager.createBan(newUser.userId, BanTypes.LEADERBOARD,"test 4")

        UsersManager.mergeUser(baseUser.userId, newUser.userId)

        val finalBans = UsersManager.getUserBans(newUser.userId).map {
            it.type
        }.sorted()

        val expBans = listOf(
            BanTypes.COMMENT.literal,
            BanTypes.CREATOR.literal,
            BanTypes.LEADERBOARD.literal
        ).sorted()

        assertContentEquals(finalBans, expBans)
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

    context(_: ApplicationData)
    private suspend fun getUserCreatorPoints(userId: Int) = UsersManager.getUserInfo(userId, 19, false)!!.creatorPoints

    @Test
    suspend fun `merge point shares`() = context(applicationData) {
        val userName = "test-name"

        val baseUser = UsersManager.createUser("test-device", userName)
        val newUser = UsersManager.createUser("test-device-b", userName)
        val altUser = UsersManager.createUser("test-device-c", userName)

        val levelId = uploadTestLevel(altUser.userId)

        LevelPointsManager.sharePoints(levelId, baseUser.userId)
        LevelPointsManager.sharePoints(levelId, newUser.userId)

        UsersManager.mergeUser(baseUser.userId, newUser.userId)

        val finalShares = LevelPointsManager.getUserSharedPoints(newUser.userId)

        val expShares = listOf(levelId)

        assertContentEquals(finalShares, expShares)
    }

    @Test
    suspend fun `moving points after user merge`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        UsersManager.mergeUser(user.userId, user2.userId)

        assertEquals(2, getUserCreatorPoints(user2.userId))
    }

    @Test
    suspend fun `moving points during merge, with shared creator points`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        LevelPointsManager.sharePoints(levelId, user2.userId)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))

        UsersManager.mergeUser(user.userId, user2.userId)

        assertEquals(2, getUserCreatorPoints(user2.userId))
    }

    @Test
    suspend fun `moving disabled points during merge, with shared creator points`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        LevelPointsManager.toggleHostPoints(levelId, true)

        LevelPointsManager.sharePoints(levelId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))

        UsersManager.mergeUser(user.userId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user2.userId))
    }
}