package dev.xyze.lychee

import dev.xyze.lychee.plugins.GJUserPrincipal
import dev.xyze.lychee.services.AccountsService
import dev.xyze.lychee.services.AuthService
import dev.xyze.lychee.services.UsersService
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
import io.ktor.server.routing.post
import io.ktor.server.testing.testApplication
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


@Testcontainers
class AuthenticationTest {
    @Container
    val dbContainer = PostgreSQLContainer("postgres:18-alpine")

    @field:TempDir
    lateinit var saveDir: Path

    lateinit var dbManager: DatabaseManager

    @BeforeEach
    fun testSetup() {
        dbManager = DatabaseManager(
            dbContainer.jdbcUrl,
            dbContainer.username,
            dbContainer.password
        )
    }

    @Test
    fun `device authentication with username overwriting`() = testApplication {
        val authService = AuthService(dbManager)
        val usersService = UsersService(dbManager)

        val deviceId = "test-device"

        val user = usersService.getUser(deviceId, "test-name1")
        assertNotNull(user)

        application {
            configureAuthentication(usersService, authService)
        }

        routing {
            authenticate("base") {
                post("/testAuth") {
                    val (user, accountId) = call.principal<GJUserPrincipal>()!!
                    val userInfo = usersService.getUserFromID(user)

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
    fun `attempted device auth with account linked`() = testApplication {
        val authService = AuthService(dbManager)
        val accountsService = AccountsService(authService, dbManager, saveDir)
        val usersService = UsersService(dbManager)

        val deviceId = "test-device"

        val user = usersService.getUser(deviceId, "test-name")
        assertNotNull(user)

        val accountId = accountsService.registerAccount("test-name", "test password", "test@test.test")
        assertNotNull(accountId)

        accountsService.updateAccountUser(accountId, user.userId)

        application {
            configureAuthentication(usersService, authService)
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
    fun `session auth`() = testApplication {
        val authService = AuthService(dbManager)
        val accountsService = AccountsService(authService, dbManager, saveDir)
        val usersService = UsersService(dbManager)

        val deviceId = "test-device"

        val user = usersService.getUser(deviceId, "test-name")
        assertNotNull(user)

        val accountId = accountsService.registerAccount("test-name", "test password", "test@test.test")
        assertNotNull(accountId)

        accountsService.updateAccountUser(accountId, user.userId)
        authService.createSession(
            accountId,
            InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))
        )

        application {
            configureAuthentication(usersService, authService)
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
    fun `session auth, mismatched accountId`() = testApplication {
        val authService = AuthService(dbManager)
        val accountsService = AccountsService(authService, dbManager, saveDir)
        val usersService = UsersService(dbManager)

        val deviceId = "test-device"

        val user = usersService.getUser(deviceId, "test-name")
        assertNotNull(user)

        val accountId = accountsService.registerAccount("test-name", "test password", "test@test.test")
        assertNotNull(accountId)

        accountsService.updateAccountUser(accountId, user.userId)
        authService.createSession(
            accountId,
            InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))
        )

        val secondaryAccountId = accountsService.registerAccount("test-name2", "test password", "test2@test.test")
        assertNotNull(secondaryAccountId)

        application {
            configureAuthentication(usersService, authService)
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
    fun `gjp2 auth`() = testApplication {
        val authService = AuthService(dbManager)
        val accountsService = AccountsService(authService, dbManager, saveDir)
        val usersService = UsersService(dbManager)

        val user = usersService.getUser("test-device", "test-name")
        assertNotNull(user)

        val accountId = accountsService.registerAccount("test-name", "test password", "test@test.test")
        assertNotNull(accountId)
        accountsService.updateAccountUser(accountId, user.userId)

        application {
            configureAuthentication(usersService, authService)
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

        assertEquals("1,1", response.bodyAsText())
    }
}