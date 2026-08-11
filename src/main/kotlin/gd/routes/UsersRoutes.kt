package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJUser
import dev.xyze.lychee.gd.models.GJUserLegacy
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.plugins.GJUserPrincipal
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import java.net.InetAddress
import kotlin.collections.joinToString
import kotlin.math.max
import kotlin.text.toIntOrNull

context(_: ApplicationData)
suspend fun updateUserScore(call: RoutingCall): Int {
    // udid=%s&accountID=%i&userName=%s&stars=%i&demons=%i&icon=%i&color1=%i&color2=%i&iconType=%i&coins=%i&special=%i&gameVersion=%i&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val (user, _) = call.principal<GJUserPrincipal>()!!

    if (UsersManager.checkStatGainsLimit(user, clientIp)) {
        return user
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
        ip = clientIp,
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

    UsersManager.updateScore(user, stats)

    return user
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun getTopCreators(call: RoutingCall): String {
    // type=top&udid=%s&accountID=%i&count=100&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val count = formParameters["count"]?.toIntOrNull()?.coerceIn(0, 250) ?: 100

    val accountId = formParameters["accountID"]
        ?.toIntOrNull()
        ?.takeUnless { it == 0 }

    val keepId = formParameters["udid"].takeIf { accountId == null }

    val creators = UsersManager.getTopUsers(UsersManager.TopStatType.CREATOR_POINTS, keepId, null, count)
    return creators.joinToString("|") { user ->
        encodeToGJFormat(GJUserLegacy.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
    }
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun getScores(call: RoutingCall): String {
    // type={top, week, relative}&udid=%s&accountID=%i&count={100, 100, 50}&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    // to follow gd server behavior, we explicitly don't check auth in this endpoint
    val count = formParameters["count"]?.toIntOrNull()?.coerceIn(0, 250) ?: 100
    val accountId = formParameters["accountID"]
        ?.toIntOrNull()
        ?.takeUnless { it == 0 }

    val keepId = formParameters["udid"].takeIf { accountId == null }

    val userId = if (accountId != null) {
        AccountsManager.userForAccount(accountId)
    } else if (keepId != null) {
        UsersManager.getUser(keepId, null)?.userId
    } else null

    val type = formParameters["type"] ?: "top"

    val gameVersion = formParameters["gameVersion"]?.toIntOrNull() ?: 19

    val sortType = when (formParameters["stat"]?.toIntOrNull()) {
        2 -> UsersManager.TopStatType.DEMONS
        3 -> UsersManager.TopStatType.SECRET_COINS
        else -> UsersManager.TopStatType.STARS
    }

    val users = when (type) {
        "top" -> UsersManager.getTopUsers(sortType, keepId, gameVersion, count)
        "relative" -> UsersManager.getRelativeUser(sortType, assertGJNonNull(userId), keepId, gameVersion, count)
        "week" -> UsersManager.getTopWeek(sortType, keepId, count, false, gameVersion)
        "creators" -> UsersManager.getTopUsers(UsersManager.TopStatType.CREATOR_POINTS, keepId, null, count)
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
context(_: ApplicationData)
suspend fun getUserInfo(call: RoutingCall): String {
    // targetAccountID=%i

    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())

    val accountId = assertGJNonNull(formParameters["targetAccountID"]?.toIntOrNull())
    val userId = AccountsManager.userForAccount(accountId) ?: throw GJError(-1)

    val userInfo = UsersManager.getUserInfo(userId, gameVersion, true)
        ?: throw GJError(-1)

    return encodeToGJFormat(GJUser.fromApiUser(userInfo))
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun searchUsers(call: RoutingCall): String {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val page = max(assertGJNonNull(formParameters["page"]?.toIntOrNull()), 0)
    val total = 10
    val query = assertGJNonNull(formParameters["str"])
    val offset = page * total

    val users = UsersManager.searchUsers(query, page, total)
    val userString = users.items.joinToString("|") { user ->
        encodeToGJFormat(GJUser.fromApiUser(user), GJEncoderOptions(additionalEscapes = listOf("|")))
    }
    val pageString = "${users.count}:$offset:$total"

    return "$userString#$pageString"
}

context(_: ApplicationData)
fun Application.configureUsers() {
    routing {
        authenticate("base") {
            post("/updateGJUserScore19.php") {
                val userId = updateUserScore(call)
                call.respondText(userId.toString())
            }
            post("/updateGJUserScore22.php") {
                val userId = updateUserScore(call)
                call.respondText(userId.toString())
            }
        }
        post("/submitGJUserInfo.php") {
            // udid=%s&accountID=%i&secret=%&levelsInfo=
            call.respondText("-1")
        }
        post("/getGJScores.php") {
            call.respondText(getScores(call))
        }
        post("/getGJScores19.php") {
            call.respondText(getScores(call))
        }
        post("/getGJScores20.php") {
            call.respondText(getScores(call))
        }
        post("/getGJCreators19.php") {
            call.respondText(getTopCreators(call))
        }
        post("/getGJUserInfo20.php") {
            call.respondText(getUserInfo(call))
        }
        post("/getGJAccountComments20.php") {
            call.respondText("#0:0:10")
        }
        post("/getGJUsers20.php") {
            call.respondText(searchUsers(call))
        }
    }
}
