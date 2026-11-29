package dev.xyze.lychee.api.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiUnauthorizedError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.api.models.ShortStatTypes
import dev.xyze.lychee.api.models.SuccessResponse
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.CronManager
import dev.xyze.lychee.plugins.GJAccountPrincipal
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.application
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jooq.lychee.enums.ActionTypes
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Properties
import kotlin.math.max
import kotlin.time.measureTimedValue

fun getVersion(): String? {
    val properties = Properties()
    val stream = object {}.javaClass.classLoader.getResourceAsStream("version.properties")

    return if (stream != null) {
        properties.load(stream)
        properties.getProperty("version")
    } else null
}

fun getLandingPage(): String? {
    return object {}.javaClass.classLoader.getResource("landing/index.html")?.readText()
}

fun getLandingScript(): String? {
    return object {}.javaClass.classLoader.getResource("landing/index.js")?.readText()
}

fun getLandingImage(): ByteArray? {
    return object {}.javaClass.classLoader.getResource("landing/lychee.webp")?.readBytes()
}

object VersionInfo {
    val version by lazy { getVersion() }
    val landingPage by lazy { getLandingPage() }
    val landingScript by lazy { getLandingScript() }
    val landingImage by lazy { getLandingImage()}
}

context(_: ApplicationData)
fun Application.configureApiActions() {
    routing {
        authenticate("api") {
            get("/v2/actions/top") {
                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 1) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(ActionsManager.getTopActions()))
            }

            get("/v2/actions") {
                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 1) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                val types = call.queryParameters.getAll("type")?.mapNotNull { t ->
                    ActionTypes.entries.find { it.literal.equals(t, true) }
                }
                val count = (call.queryParameters["count"]?.toIntOrNull() ?: 100).coerceIn(1, 250)
                val page = max(call.queryParameters["page"]?.toIntOrNull() ?: 0, 0)

                val byAccount = call.queryParameters["by_account"]?.toIntOrNull()
                val byUser = call.queryParameters["by_user"]?.toIntOrNull()
                val byIp = if (account.permissions < 3) null
                    else call.queryParameters["by_ip"]?.run {
                    try {
                        InetAddress.getByName(this)
                    } catch (_: UnknownHostException) {
                        null
                    }
                }

                val onId = call.queryParameters["on_id"]?.toIntOrNull()

                val params = ActionsManager.ActionsSearchParams(
                    limit = count,
                    page = page,
                    types = types,
                    byAccount = byAccount,
                    byUser = byUser,
                    onId = onId,
                    byIp = byIp,
                    allowIp = account.permissions >= 3,
                )

                val actions = ActionsManager.listActions(params)

                call.respond(SuccessResponse(actions))
            }
            get("/v2/cron") {
                val account = call.principal<GJAccountPrincipal>()!!

                if (account.permissions < 2) {
                    return@get call.respond(FailureResponse(ApiUnauthorizedError()))
                }

                call.respond(SuccessResponse(CronManager.getTasks()))
            }
        }

        authenticate("cron") {
            post("/v2/cron/{name}") {
                val taskName = call.parameters["name"]
                    ?: return@post call.respond(FailureResponse(ApiInvalidRequestError()))

                application.launch {
                    CronManager.performTask(taskName)
                }

                call.respond(HttpStatusCode.Accepted)
            }
        }

        rateLimit(RateLimitName("db")) {
            get("/v2/stats") {
                call.respond(SuccessResponse(ActionsManager.getFullStats()))
            }
        }

        get("/v2/stats-short") {
            call.respond(SuccessResponse(ActionsManager.getStatsShort(
                ShortStatTypes.entries.toList()
            )))
        }
        get("/v2/ping") {
            val (pingCheck, duration) = measureTimedValue { ActionsManager.getPingNumber() }

            call.respond(SuccessResponse(buildJsonObject {
                put("database_check", pingCheck)
                put("database_ping", duration.toIsoString())
                put("version", VersionInfo.version)
            }))
        }
        get("/") {
            val fetch = ShortStatTypes.entries.toList().shuffled().take(3)
            val (levelStats, duration) = measureTimedValue { ActionsManager.getStatsShort(fetch) }

            val labelForType = { type: ShortStatTypes, plural: Boolean ->
                when (type) {
                    ShortStatTypes.TOTAL_LEVELS -> if (plural) "levels" else "level"
                    ShortStatTypes.TOTAL_SONGS -> if (plural) "songs" else "song"
                    ShortStatTypes.TOTAL_COMMENTS -> if (plural) "comments" else "comment"
                    ShortStatTypes.TOTAL_USERS -> if (plural) "users" else "user"
                    ShortStatTypes.TOTAL_ACCOUNTS -> if (plural) "accounts" else "account"
                    ShortStatTypes.STARS_COLLECTED -> if (plural) "stars collected" else "star collected"
                    ShortStatTypes.DEMONS_COLLECTED -> if (plural) "demons completed" else "demon completed"
                    ShortStatTypes.POINTS_COLLECTED -> if (plural) "points collected" else "point collected"
                }
            }

            val statsDesc = levelStats.entries
                .map { (type, value) ->
                    val label = labelForType(type, value != 1)
                    "%,d %s".format(value, label)
                }
                .toList()

            val version = VersionInfo.version

            val landingPage = VersionInfo.landingPage ?:
                return@get call.respond("""
                    Hello from Lychee v$version! :)
    
                    Source: <https://codeberg.org/qimiko/lychee>
    
                    This server has ${statsDesc[0]}, ${statsDesc[1]}, and ${statsDesc[2]}!
                    (Fetched in $duration)
                """.trimIndent()
            )

            val templated = landingPage
                .replace("%%VERSION%%", version ?: "UNKNOWN")
                .replace("%%STAT_0%%", statsDesc[0])
                .replace("%%STAT_1%%", statsDesc[1])
                .replace("%%STAT_2%%", statsDesc[2])
                .replace("%%DURATION%%", duration.toString())

            call.respondText(templated, ContentType.Text.Html)
        }
        get("/lychee.webp") {
            val landingImage = VersionInfo.landingImage
                ?: return@get call.respond(HttpStatusCode.NotFound)
            call.respondBytes(landingImage, ContentType.Image.WEBP)
        }
        get("/favicon.ico") {
            val landingImage = VersionInfo.landingImage
                ?: return@get call.respond(HttpStatusCode.NotFound)
            call.respondBytes(landingImage, ContentType.Image.WEBP)
        }
    }
}