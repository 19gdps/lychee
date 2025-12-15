package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.plugins.GJUserPrincipal
import dev.xyze.lychee.services.UsersService
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.text.toIntOrNull
import kotlin.math.min

suspend fun updateUserScore(call: RoutingCall, usersService: UsersService): Int? {
    // udid=%s&accountID=%i&userName=%s&stars=%i&demons=%i&icon=%i&color1=%i&color2=%i&iconType=%i&coins=%i&special=%i&gameVersion=%i&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val gameVersion = requireNotNull(formParameters["gameVersion"]?.toIntOrNull())
    if (gameVersion != 19) {
        throw IllegalArgumentException("invalid gameVersion")
    }

    val stats = UsersService.UserStats(
        stars = formParameters["stars"]?.toIntOrNull()!!,
        demons = formParameters["demons"]?.toIntOrNull()!!,
        icon = formParameters["icon"]?.toIntOrNull()!!,
        color1 = formParameters["color1"]?.toIntOrNull()!!,
        color2 = formParameters["color2"]?.toIntOrNull()!!,
        iconType = formParameters["iconType"]?.toIntOrNull()!!,
        coins = formParameters["coins"]?.toIntOrNull()!!,
        special = formParameters["special"]?.toIntOrNull()!!,
    )

    val (user, _) = call.principal<GJUserPrincipal>()!!
    usersService.updateScore(user, stats)

    return user
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun getTopCreators(call: RoutingCall, usersService: UsersService): String {
    // type=top&udid=%s&accountID=%i&count=100&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val count = min(formParameters["count"]?.toIntOrNull() ?: 100, 100)

    val accountId = formParameters["accountID"]?.toIntOrNull()
    val keepId = formParameters["udid"].takeIf {
        accountId == null || accountId == 0
    }

    val creators = usersService.getTopUsers(true, keepId, count)
    return creators.joinToString("|") { user ->
        encodeToGJFormat(user, GJEncoderOptions(additionalEscapes = listOf("|")))
    }
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun getScores(call: RoutingCall, usersService: UsersService): String {
    // type={top, week, relative}&udid=%s&accountID=%i&count={100, 100, 50}&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val count = min(formParameters["count"]?.toIntOrNull() ?: 100, 100)

    val accountId = formParameters["accountID"]?.toIntOrNull()

    val keepId = formParameters["udid"].takeIf {
        accountId == null || accountId == 0
    }

    val type = formParameters["type"]!!

    val users = when (type) {
        "top" -> usersService.getTopUsers(false, keepId, count)
        "relative" -> usersService.getRelativeUser(accountId, keepId, count)
        "week" -> usersService.getTopWeek(keepId, count)
        else -> throw IllegalArgumentException("unknown type")
    }

    return users.joinToString("|") { user ->
        encodeToGJFormat(user, GJEncoderOptions(additionalEscapes = listOf("|")))
    }
}

fun Application.configureUsers(usersService: UsersService) {
    routing {
        authenticate("base") {
            post("/updateGJUserScore19.php") {
                try {
                    val userId = updateUserScore(call, usersService) ?: -1
                    call.respondText(userId.toString())
                } catch (e: IllegalArgumentException) {
                    call.respondText("-1")
                }
            }
        }
        post("/submitGJUserInfo.php") {
            // udid=%s&accountID=%i&secret=%&levelsInfo=
            call.respondText("-1")
        }
        post("/getGJScores19.php") {
            try {
                call.respondText(getScores(call, usersService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/getGJCreators19.php") {
            try {
                call.respondText(getTopCreators(call, usersService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
    }
}
