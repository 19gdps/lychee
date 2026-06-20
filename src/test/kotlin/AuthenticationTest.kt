package dev.xyze.lychee

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import dev.xyze.lychee.gd.GJSalt
import dev.xyze.lychee.gd.gjHashWithSalt
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.AuthManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJUserPrincipal
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.formUrlEncode
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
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
class AuthenticationTest {
    @Container
    val dbContainer = PostgreSQLContainer("postgres:18-alpine")

    @field:TempDir
    lateinit var saveDir: Path

    lateinit var dbManager: ApplicationData

    @BeforeEach
    fun testSetup() {
        dbManager = ApplicationData(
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
        block.invoke(dbManager, this@testApplication)
    }

    @Test
    fun `device authentication with no username, nonexisting user`() = testApplicationWithContext {
        val deviceId = "test-device"

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    val userInfo = UsersManager.getUserFromID(user)

                    call.respondText("$user,$accountId,${userInfo?.userName}")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf("udid" to deviceId).formUrlEncode())
        }

        assertEquals("-1", response.bodyAsText())
    }

    @Test
    fun `device authentication with no username, existing user`() = testApplicationWithContext {
        val deviceId = "test-device"
        val userName = "test-name"

        val user = UsersManager.getUser(deviceId, userName)
        assertNotNull(user)

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    val userInfo = UsersManager.getUserFromID(user)

                    call.respondText("$user,$accountId,${userInfo?.userName}")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf("udid" to deviceId).formUrlEncode())
        }

        assertEquals("${user.userId},${user.accountId},$userName", response.bodyAsText())
    }

    @Test
    fun `device authentication with username overwriting`() = testApplicationWithContext {
        val deviceId = "test-device"

        val user = UsersManager.getUser(deviceId, "test-name1")
        assertNotNull(user)

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    val userInfo = UsersManager.getUserFromID(user)

                    call.respondText("$user,$accountId,${userInfo?.userName}")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf("username" to "test-name2", "udid" to deviceId).formUrlEncode())
        }

        assertEquals("${user.userId},${user.accountId},test-name2", response.bodyAsText())
    }

    @Test
    fun `attempted device auth with account linked`() = testApplicationWithContext {
        val deviceId = "test-device"

        val user = UsersManager.getUser(deviceId, "test-name")
        assertNotNull(user)

        val accountId = AccountsManager.registerAccount("test-name", "test password", "test@test.test", InetAddress.getLocalHost())
        assertNotNull(accountId)

        AccountsManager.updateAccountUser(accountId, user.userId)

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    call.respondText("$user,$accountId")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf("username" to "test-name2", "udid" to deviceId).formUrlEncode())
        }

        assertEquals("-1", response.bodyAsText())
    }

    @Test
    fun `session auth`() = testApplicationWithContext {
        val deviceId = "test-device"

        val user = UsersManager.getUser(deviceId, "test-name")
        assertNotNull(user)

        val accountId = AccountsManager.registerAccount("test-name", "test password", "test@test.test", InetAddress.getLocalHost())
        assertNotNull(accountId)

        AccountsManager.updateAccountUser(accountId, user.userId)
        AuthManager.createSession(
            accountId,
            InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4)),
        )

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    call.respondText("$user,$accountId")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            header(HttpHeaders.XForwardedFor, "1.2.3.4")
            setBody(listOf(
                "username" to "test-name2",
                "accountID" to accountId.toString(),
                "udid" to deviceId
            ).formUrlEncode())
        }

        assertEquals("${user.userId},$accountId", response.bodyAsText())
    }

    @Test
    fun `session auth, mismatched accountId`() = testApplicationWithContext {
        val deviceId = "test-device"

        val user = UsersManager.getUser(deviceId, "test-name")
        assertNotNull(user)

        val accountId = AccountsManager.registerAccount("test-name", "test password", "test@test.test", InetAddress.getLocalHost())
        assertNotNull(accountId)

        AccountsManager.updateAccountUser(accountId, user.userId)
        AuthManager.createSession(
            accountId,
            InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4)),
        )

        val secondaryAccountId = AccountsManager.registerAccount("test-name2", "test password", "test2@test.test", InetAddress.getLocalHost())
        assertNotNull(secondaryAccountId)

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    call.respondText("$user,$accountId")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            header(HttpHeaders.XForwardedFor, "1.2.3.4")
            setBody(listOf(
                "username" to "test-name2",
                "accountID" to secondaryAccountId.toString(),
                "udid" to deviceId
            ).formUrlEncode())
        }

        assertEquals("-1", response.bodyAsText())
    }

    @Test
    fun `gjp2 auth`() = testApplicationWithContext {
        val user = UsersManager.getUser("test-device", "test-name")
        assertNotNull(user)

        val accountId = AccountsManager.registerAccount("test-name", "test password", "test@test.test", InetAddress.getLocalHost())
        assertNotNull(accountId)
        AccountsManager.updateAccountUser(accountId, user.userId)

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    call.respondText("$user,$accountId")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "username" to "test-name",
                "accountID" to accountId.toString(),
                // "test password" encoded as GJP2
                "gjp2" to "61e1eb793dd50f5cbcc9f3fc0e0c751beff82b82"
            ).formUrlEncode())
        }

        assertEquals("-1", response.bodyAsText())
    }

    @Test
    fun `gjp2 token auth`() = testApplicationWithContext {
        val user = UsersManager.getUser("test-device", "test-name")
        assertNotNull(user)

        val accountId = AccountsManager.registerAccount("test-name", "test password", "test@test.test", InetAddress.getLocalHost())
        assertNotNull(accountId)
        AccountsManager.updateAccountUser(accountId, user.userId)

        val gjp2Token = AuthManager.assignGJP2Token(accountId)

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    call.respondText("$user,$accountId")
                }
            }
        }

        val response = client.post("/testAuth") {
            header(HttpHeaders.ContentType, ContentType.Application.FormUrlEncoded.toString())
            setBody(listOf(
                "username" to "test-name",
                "accountID" to accountId.toString(),
                "gjp2" to gjHashWithSalt(gjp2Token, GJSalt.GJP2)
            ).formUrlEncode())
        }

        assertEquals("1,1", response.bodyAsText())
    }

    @Test
    fun `token auth`() = testApplicationWithContext {
        val user = UsersManager.getUser("test-device", "test-name")
        assertNotNull(user)

        val accountId = AccountsManager.registerAccount("test-name", "test password", "test@test.test", InetAddress.getLocalHost())
        assertNotNull(accountId)
        AccountsManager.updateAccountUser(accountId, user.userId)

        val token = AuthManager.createToken(
            accountId,
            InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))
        )

        application {
            configureAuthentication()
        }

        routing {
            authenticate("base") {
                get("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    call.respondText("$user,$accountId")
                }
            }
        }

        val response = client.get("/testAuth") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }

        assertEquals("1,1", response.bodyAsText())
    }
}