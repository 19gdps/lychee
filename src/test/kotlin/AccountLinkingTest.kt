package dev.xyze.lychee

import dev.xyze.lychee.gd.routes.configureAccounts
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.UsersManager
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.formUrlEncode
import io.ktor.server.testing.testApplication
import org.jooq.lychee.enums.BanTypes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.junit.jupiter.api.io.TempDir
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
    }

    @Test
    fun `normal linking`() = testApplication {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val notExpUser = UsersManager.createUser("test-device2", "hi", applicationData)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost(), applicationData)
        AccountsManager.verifyAccount(accountId, true, applicationData)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication(applicationData)

            configureAccounts(applicationData)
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

        val expUser = AccountsManager.userForAccount(accountId, applicationData)
        assertNotNull(expUser)
        assertNotEquals(notExpUser.userId, expUser)

        assertEquals("$accountId,$expUser", response.bodyAsText())
    }

    @Test
    fun `linking with user move`() = testApplication {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser(deviceId, userName, applicationData)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost(), applicationData)
        AccountsManager.verifyAccount(accountId, true, applicationData)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication(applicationData)

            configureAccounts(applicationData)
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
    fun `linking with forced new user`() = testApplication {
        val deviceId = "S15210001000"
        val userName = "test-name"
        val password = "test password"

        val notExpUser = UsersManager.getUser(deviceId, userName, applicationData)
        assertNotNull(notExpUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost(), applicationData)
        AccountsManager.verifyAccount(accountId, true, applicationData)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication(applicationData)

            configureAccounts(applicationData)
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

        val expUser = AccountsManager.userForAccount(accountId, applicationData)
        assertNotNull(expUser)
        assertNotEquals(notExpUser.userId, expUser)
        assertEquals("$accountId,$expUser", response.bodyAsText())
    }

    @Test
    fun `linking with user merge`() = testApplication {
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser("test-device", userName, applicationData)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost(), applicationData)
        AccountsManager.verifyAccount(accountId, true, applicationData)
        AccountsManager.updateAccountUser(accountId, expUser.userId, applicationData)
        UsersManager.clearUserDevice(expUser.userId, applicationData)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication(applicationData)

            configureAccounts(applicationData)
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
    fun `linking merge with invalid device`() = testApplication {
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.getUser("test-device", userName, applicationData)
        assertNotNull(expUser)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost(), applicationData)
        AccountsManager.verifyAccount(accountId, true, applicationData)
        AccountsManager.updateAccountUser(accountId, expUser.userId, applicationData)
        UsersManager.clearUserDevice(expUser.userId, applicationData)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication(applicationData)

            configureAccounts(applicationData)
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
    fun `device id reuse after merge`() = testApplication {
        val deviceId = "test-device"
        val userName = "test-name"
        val password = "test password"

        val expUser = UsersManager.createUser(deviceId, "hi", applicationData)

        val accountId = AccountsManager.registerAccount(userName, password, "test@test.test", InetAddress.getLocalHost(), applicationData)
        AccountsManager.verifyAccount(accountId, true, applicationData)

        application {
            configureSerialization()
            configureRouting()
            configureAuthentication(applicationData)

            configureAccounts(applicationData)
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

        val newUser = UsersManager.createUser(deviceId, "hi", applicationData)
        assertNotEquals(expUser.userId, newUser.userId)
    }

    @Test
    suspend fun `merge bans`() {
        val userName = "test-name"

        val baseUser = UsersManager.createUser("test-device", userName, applicationData)
        val newUser = UsersManager.createUser("test-device-b", userName, applicationData)

        UsersManager.createBan(baseUser.userId, BanTypes.COMMENT,"test 1", applicationData)
        UsersManager.createBan(baseUser.userId, BanTypes.CREATOR,"test 2", applicationData)
        UsersManager.createBan(newUser.userId, BanTypes.CREATOR,"test 3", applicationData)
        UsersManager.createBan(newUser.userId, BanTypes.LEADERBOARD,"test 4", applicationData)

        UsersManager.mergeUser(baseUser.userId, newUser.userId, applicationData)

        val finalBans = UsersManager.getUserBans(newUser.userId, applicationData).map {
            it.type
        }.sorted()

        val expBans = listOf(
            BanTypes.COMMENT.literal,
            BanTypes.CREATOR.literal,
            BanTypes.LEADERBOARD.literal
        ).sorted()

        assertContentEquals(finalBans, expBans)
    }
}