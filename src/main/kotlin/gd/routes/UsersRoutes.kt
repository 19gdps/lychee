package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.GDPSUserAgent
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJUser
import dev.xyze.lychee.gd.models.GJUserLegacy
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJUserPrincipal
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.collections.joinToString
import kotlin.math.max
import kotlin.text.toIntOrNull
import kotlin.math.min

suspend fun updateUserScore(call: RoutingCall, application: ApplicationData): Int {
    // udid=%s&accountID=%i&userName=%s&stars=%i&demons=%i&icon=%i&color1=%i&color2=%i&iconType=%i&coins=%i&special=%i&gameVersion=%i&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())
    val color2 = assertGJNonNull(formParameters["color2"]?.toIntOrNull())

    val stats = UsersManager.UserStats(
        stars = assertGJNonNull(formParameters["stars"]?.toIntOrNull()),
        demons = assertGJNonNull(formParameters["demons"]?.toIntOrNull()),
        icon = assertGJNonNull(formParameters["icon"]?.toIntOrNull()),
        color1 = assertGJNonNull(formParameters["color1"]?.toIntOrNull()),
        color2 = color2,
        iconType = assertGJNonNull(formParameters["iconType"]?.toIntOrNull()),
        coins = assertGJNonNull(formParameters["coins"]?.toIntOrNull()),
        special = assertGJNonNull(formParameters["special"]?.toIntOrNull()),
        gameVersion = gameVersion,
        diamonds = formParameters["diamonds"]?.toIntOrNull() ?: 0,
        color3 = formParameters["color3"]?.toIntOrNull() ?: color2,
        accIcon = formParameters["accIcon"]?.toIntOrNull() ?: 0,
        accShip = formParameters["accShip"]?.toIntOrNull() ?: 0,
        accBall = formParameters["accBall"]?.toIntOrNull() ?: 0,
        accUfo = formParameters["accUfo"]?.toIntOrNull() ?: 0,
        accWave = formParameters["accWave"]?.toIntOrNull() ?: 0,
        accRobot = formParameters["accRobot"]?.toIntOrNull() ?: 0,
        accSpider = formParameters["accSpider"]?.toIntOrNull() ?: 0,
        accExplosion = formParameters["accExplosion"]?.toIntOrNull() ?: 0,
        accSwing = formParameters["accSwing"]?.toIntOrNull() ?: 0,
        accJetpack = formParameters["accJetpack"]?.toIntOrNull() ?: 0,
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

    val creators = UsersManager.getTopUsers(UsersManager.TopStatType.CREATOR_POINTS, keepId, null, count, application)
    return creators.joinToString("|") { user ->
        encodeToGJFormat(GJUserLegacy.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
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

    val userId = if (accountId != null) {
        AccountsManager.userForAccount(accountId, application)
    } else if (keepId != null) {
        UsersManager.getUser(keepId, null, application)?.userId
    } else null

    val type = assertGJNonNull(formParameters["type"])

    val gameVersion = formParameters["gameVersion"]?.toIntOrNull() ?: 19

    val sortType = when (formParameters["stat"]?.toIntOrNull()) {
        2 -> UsersManager.TopStatType.DEMONS
        3 -> UsersManager.TopStatType.SECRET_COINS
        else -> UsersManager.TopStatType.STARS
    }

    val users = when (type) {
        "top" -> UsersManager.getTopUsers(sortType, keepId, gameVersion, count, application)
        "relative" -> UsersManager.getRelativeUser(sortType, assertGJNonNull(userId), keepId, gameVersion, count, application)
        "week" -> UsersManager.getTopWeek(sortType, keepId, count, false, application)
        "creators" -> UsersManager.getTopUsers(UsersManager.TopStatType.CREATOR_POINTS, keepId, null, count, application)
        else -> throw InvalidGJRequestException()
    }

    return if (gameVersion >= 20) {
        users.joinToString("|") { user ->
            encodeToGJFormat(GJUser.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
        }
    } else {
        users.joinToString("|") { user ->
            encodeToGJFormat(GJUserLegacy.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun getUserInfo(call: RoutingCall, application: ApplicationData): String {
    // targetAccountID=%i

    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())

    val accountId = assertGJNonNull(formParameters["targetAccountID"]?.toIntOrNull())
    val userId = AccountsManager.userForAccount(accountId, application) ?: throw GJError(-1)

    val userInfo = UsersManager.getUserInfo(userId, gameVersion, true, application)
    return encodeToGJFormat(GJUser.fromApiUser(userInfo))
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun searchUsers(call: RoutingCall, application: ApplicationData): String {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val page = max(assertGJNonNull(formParameters["page"]?.toIntOrNull()), 0)
    val total = 10
    val query = assertGJNonNull(formParameters["str"])
    val offset = page * total

    val users = UsersManager.searchUsers(query, page, total, application)
    val userString = users.items.joinToString("|") { user ->
        encodeToGJFormat(GJUser.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
    }
    val pageString = "${users.count}:$offset:$total"

    return "$userString#$pageString"
}

fun Application.configureUsers(application: ApplicationData) {
    routing {
        authenticate("base") {
            post("/updateGJUserScore19.php") {
                val userId = updateUserScore(call, application)
                call.respondText(userId.toString())
            }
            post("/updateGJUserScore22.php") {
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
        post("/getGJScores20.php") {
            call.respondText(getScores(call, application))
        }
        post("/getGJCreators19.php") {
            call.respondText(getTopCreators(call, application))
        }
        post("/getGJUserInfo20.php") {
            call.respondText(getUserInfo(call, application))
        }
        post("/getGJAccountComments20.php") {
            call.respondText("#0:0:10")
        }
        post("/getGJUsers20.php") {
            call.respondText(searchUsers(call, application))
        }
    }
}
