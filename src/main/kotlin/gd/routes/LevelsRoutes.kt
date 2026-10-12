package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiLevelUser
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.GDPSUserAgent
import dev.xyze.lychee.gd.GJSalt
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.gjHashWithSalt
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJLevel
import dev.xyze.lychee.gd.models.GJMapPack
import dev.xyze.lychee.gd.models.GJSong
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.CommentsManager
import dev.xyze.lychee.managers.LevelActionsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.utils.WordFilter
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlinx.serialization.ExperimentalSerializationApi
import org.jooq.lychee.enums.BanTypes
import java.net.InetAddress
import java.security.MessageDigest

context(applicationData: ApplicationData)
suspend fun uploadLevel(call: RoutingCall): Int {
    // udid=%s&accountID=%i&userName=%s&levelID=%i&levelName=%s&levelDesc=%s
    // levelVersion=%i&levelLength=%i&audioTrack=%i&gameVersion=%i&auto=%i&password=%i
    // original=%i&twoPlayer=%i&songID=%i&objects=%i
    // &levelString=
    // &levelReplay=
    // &secret=

    // optional params:
    // &extraString=

    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())
    if (gameVersion != 19) {
        return -1
    }

    val (user, account, permissions) = call.principal<GJUserPrincipal>()!!

    if (!applicationData.generalConfig.unregisteredSubmissions && account == null) {
        throw InvalidGJRequestException()
    }

    val isBanned = UsersManager.hasBan(user, BanTypes.CREATOR)
    if (isBanned) {
        throw GJError(-1)
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    if (LevelsManager.hasUploadedInPastMinute(user, clientIp)) {
        return -1
    }

    if (permissions < 1 && LevelsManager.uploadedInPastDay(user, clientIp) >= 5) {
        return -1
    }

    val levelName = assertGJNonNull(formParameters["levelName"]
        ?.run { WordFilter.filterAndCheck(this) }
        ?.takeIf { it.isNotEmpty() })

    // nice parsing. lol
    val info = LevelsManager.UploadLevelData(
        name = levelName,
        description = WordFilter.filter(assertGJNonNull(formParameters["levelDesc"])),
        version = assertGJNonNull(formParameters["levelVersion"]?.toIntOrNull()),
        length = assertGJNonNull(formParameters["levelLength"]?.toIntOrNull()),
        audioTrack = assertGJNonNull(formParameters["audioTrack"]?.toIntOrNull()),
        gameVersion = gameVersion,
        auto = formParameters["auto"] == "1",
        password = assertGJNonNull(formParameters["password"]?.toIntOrNull()),
        original = assertGJNonNull(formParameters["original"]?.toIntOrNull()),
        twoPlayer = formParameters["twoPlayer"] == "1",
        songId = assertGJNonNull(formParameters["songID"]?.toIntOrNull()),
        objectCount = assertGJNonNull(formParameters["objects"]?.toIntOrNull()),
        replayString = assertGJNonNull(formParameters["levelReplay"]),
        capacityString = formParameters["extraString"],
        uploadIp = clientIp
    )

    val levelString = assertGJNonNull(formParameters["levelString"]).trimEnd('\u0000')
    if (levelString.isEmpty()) {
        throw InvalidGJRequestException()
    }

    val levelHash = MessageDigest.getInstance("SHA-256")
        .digest(levelString.toByteArray())
        .toHexString()

    val levelPath = LevelsManager.storeLevelData(levelString)

    return LevelsManager.uploadLevel(info, account, user, levelPath, levelHash, false)
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun searchLevels(call: RoutingCall): String {
    // type=%i&str=%s&diff=%s&len=%s&page=%i&total=%i&uncompleted=%i&featured=%i&original=%i&twoPlayer=%i&gameVersion=%i&secret=
    // optional params:
    // &noStar=1
    // &star=1
    // &song=
    // &customSong=1
    // &completedLevels=
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val realGameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())
    val gameVersion = min(realGameVersion, 19)

    val typeParam = formParameters["type"]?.toIntOrNull() ?: 0
    val typeValue = LevelsManager.SearchLevelType.fromInt(typeParam)

    val requestedCount = if (typeValue == LevelsManager.SearchLevelType.LIST) 100 else 10

    var requestedLengths = formParameters["len"]?.split(',')
        ?.mapNotNull { it.toIntOrNull() }

    // 1.9 does not have extra-long search filters, so include it with long length
    if (requestedLengths != null && gameVersion <= 19 && requestedLengths.contains(3)) {
        requestedLengths = requestedLengths.plus(4)
    }

    val params = LevelsManager.SearchLevelData(
        query = formParameters["str"] ?: "",
        type = LevelsManager.SearchLevelType.fromInt(typeParam),
        diff = formParameters["diff"]?.split(',')?.mapNotNull { it.toIntOrNull() },
        len = requestedLengths,
        page = formParameters["page"]?.toIntOrNull() ?: 0,
        total = formParameters["total"]?.toIntOrNull() ?: 0,
        count = requestedCount,
        onlyCompleted = formParameters["onlyCompleted"] == "1",
        uncompleted = formParameters["uncompleted"] == "1",
        featured = formParameters["featured"] == "1",
        epic = formParameters["epic"] == "1",
        original = formParameters["original"] == "1",
        twoPlayer = formParameters["twoPlayer"] == "1",
        gameVersion = gameVersion,
        noStar = formParameters["noStar"] == "1",
        star = formParameters["star"] == "1",
        // 0 -> null as gdbrowser relies on this behavior
        audioTrack = formParameters["song"]?.toIntOrNull()?.takeUnless { it == 0 },
        customSong = formParameters["customSong"] == "1" ,
        completedLevels = formParameters["completedLevels"]
            ?.removeSurrounding("(", ")")
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull() },
        followed = formParameters["followed"]
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull() },
        noReupload = formParameters["noReupload"] == "1",
        currentUser = userInfo?.userId
    )

    val searchResults = LevelsManager.searchLevels(params)

    val levels = mutableListOf<GJLevel>()
    val songs = mutableMapOf<Int, GJSong>()
    val users = mutableMapOf<Int, ApiLevelUser>()

    var hashString = ""

    for (record in searchResults.items) {
        val levelData = GJLevel.fromApiLevel(record, realGameVersion >= 20)
        levels.add(levelData)

        val levelRevision = record.revisions.first()

        if (levelRevision.song != null && !songs.contains(levelData.songId)) {
            songs[levelData.songId] = GJSong.fromApiSong(levelRevision.song)
        }

        if (!users.contains(levelData.authorId)) {
            users[levelData.authorId] = record.author
        }

        val levelIdString = levelData.id.toString()

        // all 1.9 gdps levels have unverified coins
        hashString += "${levelIdString.first()}${levelIdString.last()}${levelData.stars}0"
    }

    val levelString = levels.joinToString("|") { level ->
        encodeToGJFormat(level, GJEncoderOptions(additionalEscapes = listOf("|", "#")))
    }
    val songString = songs.values.joinToString("~:~") { song ->
        encodeToGJFormat(song, GJEncoderOptions(overrideSeparator = "~|~", additionalEscapes = listOf("#", "~:~")))
    }
    val usersString = users.values.joinToString("|") { (userId, userName, accountId) ->
        val cleanUserName = userName.filterNot { c -> c == '#' || c == '|' }
        "$userId:$cleanUserName:${accountId ?: 0}"
    }

    val total = 10
    val offset = params.page * total

    val pageString = "${searchResults.count}:$offset:$total"

    if (realGameVersion >= 20) {
        val hash = gjHashWithSalt(hashString, GJSalt.LEVELS)
        return "$levelString#$usersString#$songString#$pageString#$hash"
    } else {
        return "$levelString#$usersString#$songString#$pageString"
    }
}

private fun genLevelSeed(levelString: String): String {
    if (levelString.length <= 40)
        return gjHashWithSalt(levelString, GJSalt.LEVELS)

    val dist = levelString.length / 40

    val d = buildString(40) {
        repeat(40) { i ->
            append(levelString[dist * i])
        }
    }

    return gjHashWithSalt(d, GJSalt.LEVELS)
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun downloadLevel(call: RoutingCall): String {
    // levelID=%i&inc=%i&extras=%i&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val id = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val extras = formParameters["extras"] == "1" && (userInfo?.permissions ?: 0) >= 1

    val gameVersion = formParameters["gameVersion"]?.toIntOrNull() ?: 0

    val baseLevel = LevelsManager.downloadLevel(id, true, extras)
        ?: throw GJError(-1)
    val level = GJLevel.fromApiLevel(baseLevel, gameVersion > 20)

    val gdpsInfo = GDPSUserAgent.parse(call.request.userAgent())
    val hasIncBug = gdpsInfo != null && !gdpsInfo.newerThan(9, 0, 4)
    var countDownload = formParameters["inc"] == "1"

    if (hasIncBug) {
       countDownload = !countDownload
    }

    if (countDownload) {
        LevelActionsManager.addLevelDownload(id, clientIp, userInfo?.userId)
    }

    val levelData = encodeToGJFormat(level, GJEncoderOptions(additionalEscapes = listOf("#")))
    if (gameVersion < 20) {
        return levelData
    }

    val levelRevision = baseLevel.revisions.first()

    // this hash is dumb
    val hash1 = genLevelSeed(level.levelData ?: "")

    val demonValue = if (level.demon) 1 else 0
    val hash2Seed = "${level.authorId},${level.stars},$demonValue,${level.id},0,${level.featureScore},${levelRevision.password},0"
    val hash2 = gjHashWithSalt(hash2Seed, GJSalt.LEVELS)

    return "$levelData#$hash1#$hash2"
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun listMapPacks(call: RoutingCall): String {
    // page=%i&gameVersion=19&binaryVersion=25&secret=Wmfd2893gb7
    // page=0&gameVersion=19&isVerify=1&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())

    val page = assertGJNonNull(formParameters["page"]?.toIntOrNull())
    val isVerify = formParameters["isVerify"] == "1"
    val isBrowser = formParameters["gdbrowser"] == "1"

    // gdbrowser would make a million requests to fetch the map pack list if nothing was stopping it
    val response = if (isVerify || isBrowser)
        LevelsManager.getAllMapPacks()
    else LevelsManager.getMapPacks(page)

    var hashString = ""

    val packString = response.items.joinToString("|") { pack ->
        val gjPack = GJMapPack.fromApiPack(pack)
        val packId = pack.id.toString()
        hashString += "${packId.first()}${packId.last()}${gjPack.stars}${gjPack.coins}"

        encodeToGJFormat(gjPack, GJEncoderOptions(additionalEscapes = listOf("|", "#")))
    }

    val total = 10
    val offset = page * total

    val pageString = "${response.count}:$offset:${response.items.size}"

    if (gameVersion >= 20) {
        val hash = gjHashWithSalt(hashString, GJSalt.LEVELS)
        return "$packString#$pageString#$hash"
    } else {
        return "$packString#$pageString"
    }
}

context(_: ApplicationData)
suspend fun likeItem(call: RoutingCall) {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val itemId = assertGJNonNull(formParameters["itemID"]?.toLongOrNull())
    val liked = formParameters["like"] == "1"
    val type = assertGJNonNull(formParameters["type"]?.toIntOrNull())

    when (type) {
        1 -> LevelActionsManager.likeLevel(itemId.toInt(), liked, clientIp, userInfo?.userId, userInfo?.accountId != null)
        2 -> CommentsManager.likeComment(itemId, liked, clientIp, userInfo?.userId)
        else -> throw InvalidGJRequestException()
    }
}

context(_: ApplicationData)
suspend fun reportLevel(call: RoutingCall) {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val itemId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())

    LevelActionsManager.addLevelReport(itemId, clientIp, userInfo?.userId)
}

context(_: ApplicationData)
suspend fun rateLevel(call: RoutingCall) {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val itemId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val rating = assertGJNonNull(formParameters["rating"]?.toIntOrNull())

    LevelActionsManager.suggestLevelDifficulty(itemId, rating, clientIp, userInfo?.userId)
}

context(_: ApplicationData)
suspend fun rateLevelStars(call: RoutingCall) {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val itemId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val rating = assertGJNonNull(formParameters["rating"]?.toIntOrNull())

    LevelActionsManager.suggestLevelStars(itemId, rating, clientIp, userInfo?.userId)
}

context(_: ApplicationData)
suspend fun deleteLevel(call: RoutingCall): String {
    // udid={}&accountID={}&levelID={}&secret=Wmfv2898gc9

    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfv2898gc9") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()!!
    val levelId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())

    if (userInfo.permissions > 1 || LevelsManager.canDeleteLevel(levelId, userInfo.userId)) {
        ActionsManager.insertLevelDelete(ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId,
            userId = userInfo.userId,
            ip = clientIp
        ), levelId)
        LevelsManager.markLevelDeleted(levelId)
        return "1"
    }

    return "-1"
}

context(_: ApplicationData)
fun Application.configureLevels() {
    routing {
        authenticate("base") {
            post("/uploadGJLevel19.php") {
                val levelId = uploadLevel(call)
                call.respondText(levelId.toString())
            }
            post("/deleteGJLevelUser19.php") {
                call.respondText(deleteLevel(call))
            }
            post("/deleteGJLevelUser20.php") {
                call.respondText(deleteLevel(call))
            }
        }
        authenticate("base", optional = true) {
            post("/getGJLevels19.php") {
                call.respondText(searchLevels(call))
            }
            post("/getGJLevels21.php") {
                call.respondText(searchLevels(call))
            }
            post("/downloadGJLevel19.php") {
                call.respondText(downloadLevel(call))
            }
            post("/downloadGJLevel22.php") {
                call.respondText(downloadLevel(call))
            }
            post("/likeGJItem.php") {
                likeItem(call)
                call.respondText("1")
            }
            post("/likeGJItem211.php") {
                likeItem(call)
                call.respondText("1")
            }
            post("/reportGJLevel.php") {
                reportLevel(call)
                call.respondText("1")
            }
            post("/rateGJLevel.php") {
                rateLevel(call)
                call.respondText("1")
            }
            post("/rateGJStars.php") {
                rateLevelStars(call)
                call.respondText("1")
            }
            post("/rateGJStars211.php") {
                rateLevelStars(call)
                call.respondText("1")
            }
        }
        post("/getGJMapPacks.php") {
            call.respondText(listMapPacks(call))
        }
        post("/getGJMapPacks21.php") {
            call.respondText(listMapPacks(call))
        }
    }
}
