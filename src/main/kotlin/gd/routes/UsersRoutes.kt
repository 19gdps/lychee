package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJUser
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJUserPrincipal
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.text.toIntOrNull
import kotlin.math.min

suspend fun updateUserScore(call: RoutingCall, application: ApplicationData): Int {
    // udid=%s&accountID=%i&userName=%s&stars=%i&demons=%i&icon=%i&color1=%i&color2=%i&iconType=%i&coins=%i&special=%i&gameVersion=%i&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())
    if (gameVersion != 19) {
        throw InvalidGJRequestException()
    }

    val stats = UsersManager.UserStats(
        stars = assertGJNonNull(formParameters["stars"]?.toIntOrNull()),
        demons = assertGJNonNull(formParameters["demons"]?.toIntOrNull()),
        icon = assertGJNonNull(formParameters["icon"]?.toIntOrNull()),
        color1 = assertGJNonNull(formParameters["color1"]?.toIntOrNull()),
        color2 = assertGJNonNull(formParameters["color2"]?.toIntOrNull()),
        iconType = assertGJNonNull(formParameters["iconType"]?.toIntOrNull()),
        coins = assertGJNonNull(formParameters["coins"]?.toIntOrNull()),
        special = assertGJNonNull(formParameters["special"]?.toIntOrNull()),
    )

    val (user, _) = call.principal<GJUserPrincipal>()!!
    UsersManager.updateScore(user, stats, application)

    return user
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun getTopCreators(call: RoutingCall, application: ApplicationData): String {
    // type=top&udid=%s&accountID=%i&count=100&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val count = min(formParameters["count"]?.toIntOrNull() ?: 100, 100)

    val accountId = formParameters["accountID"]?.toIntOrNull()
    val keepId = formParameters["udid"].takeIf {
        accountId == null || accountId == 0
    }

    val creators = UsersManager.getTopUsers(UsersManager.TopStatType.CREATOR_POINTS, keepId, count, application)
    return creators.joinToString("|") { user ->
        encodeToGJFormat(GJUser.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
    }
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun getScores(call: RoutingCall, application: ApplicationData): String {
    // type={top, week, relative}&udid=%s&accountID=%i&count={100, 100, 50}&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val count = min(formParameters["count"]?.toIntOrNull() ?: 100, 100)

    val accountId = formParameters["accountID"]?.toIntOrNull()

    val keepId = formParameters["udid"].takeIf {
        accountId == null || accountId == 0
    }

    val type = assertGJNonNull(formParameters["type"])

    val users = when (type) {
        "top" -> UsersManager.getTopUsers(UsersManager.TopStatType.STARS, keepId, count, application)
        "relative" -> UsersManager.getRelativeUser(UsersManager.TopStatType.STARS, accountId, keepId, count, application)
        "week" -> UsersManager.getTopWeek(UsersManager.TopStatType.STARS, keepId, count, false, application)
        else -> throw InvalidGJRequestException()
    }

    return users.joinToString("|") { user ->
        encodeToGJFormat(GJUser.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
    }
}

fun Application.configureUsers(application: ApplicationData) {
    routing {
        authenticate("base") {
            post("/updateGJUserScore19.php") {
                val userId = updateUserScore(call, application)
                call.respondText(userId.toString())
            }
        }
        post("/submitGJUserInfo.php") {
            // udid=%s&accountID=%i&secret=%&levelsInfo=
            call.respondText("-1")
        }
        post("/getGJScores19.php") {
            call.respondText(getScores(call, application))
        }
        post("/getGJCreators19.php") {
            call.respondText(getTopCreators(call, application))
        }
    }
}
