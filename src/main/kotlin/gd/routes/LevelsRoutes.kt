package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiLevelUser
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJLevel
import dev.xyze.lychee.gd.models.GJSong
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.services.CommentsService
import dev.xyze.lychee.services.LevelsService
import dev.xyze.lychee.utils.WordFilter
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlinx.serialization.ExperimentalSerializationApi
import java.net.InetAddress

suspend fun uploadLevel(call: RoutingCall, levelsService: LevelsService): Int {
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

    val (user, account) = call.principal<GJUserPrincipal>()!!

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    if (levelsService.hasUploadedInPastHour(user, clientIp)) {
        return -1
    }

    // nice parsing. lol
    val info = LevelsService.UploadLevelData(
        name = WordFilter.filter(assertGJNonNull(formParameters["levelName"])),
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

    val levelPath = levelsService.storeLevelData(assertGJNonNull(formParameters["levelString"]))

    return levelsService.uploadLevel(info, account, user, levelPath)
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun searchLevels(call: RoutingCall, levelsService: LevelsService): String {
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

    val gameVersion = min(assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull()), 19)

    val typeParam = assertGJNonNull(formParameters["type"]?.toIntOrNull())

    val params = LevelsService.SearchLevelData(
        query = assertGJNonNull(formParameters["str"]),
        type = LevelsService.SearchLevelType.fromInt(typeParam),
        diff = formParameters["diff"]?.split(',')?.mapNotNull { it.toIntOrNull() },
        len = formParameters["len"]?.split(',')?.mapNotNull { it.toIntOrNull() },
        page = assertGJNonNull(formParameters["page"]?.toIntOrNull()),
        total = assertGJNonNull(formParameters["total"]?.toIntOrNull()),
        uncompleted = formParameters["uncompleted"] == "1",
        featured = formParameters["featured"] == "1",
        epic = formParameters["epic"] == "1",
        original = formParameters["original"] == "1",
        twoPlayer = formParameters["twoPlayer"] == "1",
        gameVersion = gameVersion,
        noStar = formParameters["noStar"] == "1",
        star = formParameters["star"] == "1",
        audioTrack = formParameters["song"]?.toIntOrNull(),
        customSong = formParameters["customSong"] == "1" ,
        completedLevels = formParameters["completedLevels"]
            ?.removeSurrounding("(", ")")
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull() },
        currentUser = userInfo?.userId
    )

    val searchResults = levelsService.searchLevels(params)

    val levels = mutableListOf<GJLevel>()
    val songs = mutableMapOf<Int, GJSong>()
    val users = mutableMapOf<Int, ApiLevelUser>()

    for (record in searchResults.levels) {
        val levelData = GJLevel.fromApiLevel(record)
        levels.add(levelData)

        if (record.song != null && !songs.contains(levelData.songId)) {
            songs[levelData.songId] = GJSong.fromApiSong(record.song)
        }

        if (!users.contains(levelData.authorId)) {
            users[levelData.authorId] = record.author
        }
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

    val pageString = "${searchResults.total}:$offset:$total"

    return "$levelString#$usersString#$songString#$pageString"
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun downloadLevel(call: RoutingCall, levelsService: LevelsService): String {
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
    val extras = formParameters["extras"] == "1"

    val level = levelsService.downloadLevel(id, extras)
        ?.let { GJLevel.fromApiLevel(it) } ?: throw GJError(-1)

    val countDownload = formParameters["inc"] == "1"
    if (countDownload) {
        levelsService.addLevelDownload(id, clientIp, userInfo?.userId)
    }

    return encodeToGJFormat(level, GJEncoderOptions(additionalEscapes = listOf("#")))
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun listMapPacks(call: RoutingCall, levelsService: LevelsService): String {
    // page=%i&gameVersion=19&binaryVersion=25&secret=Wmfd2893gb7
    // page=0&gameVersion=19&isVerify=1&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val gameVersion = assertGJNonNull(formParameters["gameVersion"]?.toIntOrNull())
    if (gameVersion != 19) {
        throw InvalidGJRequestException()
    }

    val page = assertGJNonNull(formParameters["page"]?.toIntOrNull())
    val isVerify = formParameters["isVerify"]?.toIntOrNull() == 1

    val response = if (isVerify)
        levelsService.getAllMapPacks()
    else levelsService.getMapPacks(page)

    val packString = response.packs.joinToString("|") { pack ->
        encodeToGJFormat(pack, GJEncoderOptions(additionalEscapes = listOf("|", "#")))
    }

    val pageString = "${response.count}:${response.offset}:${response.packs.size}"

    return "$packString#$pageString"
}

suspend fun likeItem(call: RoutingCall, levelsService: LevelsService, commentsService: CommentsService) {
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
        1 -> levelsService.likeLevel(itemId.toInt(), liked, clientIp, userInfo?.userId)
        2 -> commentsService.likeComment(itemId, liked, clientIp, userInfo?.userId)
        else -> throw InvalidGJRequestException()
    }
}

suspend fun reportLevel(call: RoutingCall, levelsService: LevelsService) {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val userInfo = call.principal<GJUserPrincipal>()

    val itemId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())

    levelsService.addLevelReport(itemId, clientIp, userInfo?.userId)
}

suspend fun rateLevel(call: RoutingCall, levelsService: LevelsService) {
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

    levelsService.suggestLevelDifficulty(itemId, rating, clientIp, userInfo?.userId)
}

suspend fun rateLevelStars(call: RoutingCall, levelsService: LevelsService) {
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

    levelsService.suggestLevelStars(itemId, rating, clientIp, userInfo?.userId)
}

suspend fun deleteLevel(call: RoutingCall, levelsService: LevelsService, applicationData: ApplicationData): String {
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

    if (userInfo.permissions > 1 || levelsService.canDeleteLevel(levelId, userInfo.userId)) {
        ActionsManager.insertLevelDelete(ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId,
            userId = userInfo.userId,
            ip = clientIp
        ), levelId, application = applicationData)
        levelsService.markLevelDeleted(levelId)
        return "1"
    }

    return "-1"
}

fun Application.configureLevels(levelsService: LevelsService, commentsService: CommentsService, applicationData: ApplicationData) {
    routing {
        authenticate("base") {
            post("/uploadGJLevel19.php") {
                val levelId = uploadLevel(call, levelsService)
                call.respondText(levelId.toString())
            }
            post("/deleteGJLevelUser19.php") {
                call.respondText(deleteLevel(call, levelsService, applicationData))
            }
        }
        authenticate("optional") {
            post("/getGJLevels19.php") {
                call.respondText(searchLevels(call, levelsService))
            }
            post("/downloadGJLevel19.php") {
                call.respondText(downloadLevel(call, levelsService))
            }
            post("/likeGJItem.php") {
                likeItem(call, levelsService, commentsService)
                call.respondText("1")
            }
            post("/reportGJLevel.php") {
                reportLevel(call, levelsService)
                call.respondText("1")
            }
            post("/rateGJLevel.php") {
                rateLevel(call, levelsService)
                call.respondText("1")
            }
            post("/rateGJStars.php") {
                rateLevelStars(call, levelsService)
                call.respondText("1")
            }
        }
        post("/getGJMapPacks.php") {
            call.respondText(listMapPacks(call, levelsService))
        }
    }
}
