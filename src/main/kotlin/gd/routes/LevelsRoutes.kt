package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.services.LevelsService
import kotlin.math.min
import kotlinx.serialization.ExperimentalSerializationApi

suspend fun uploadLevel(call: RoutingCall, levelsService: LevelsService): Int? {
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
        throw IllegalArgumentException("invalid secret")
    }

    val gameVersion = requireNotNull(formParameters["gameVersion"]?.toIntOrNull())
    if (gameVersion != 19) {
        return -1
    }

    val (user, _) = call.principal<GJUserPrincipal>()!!

    // nice parsing. lol
    val info = LevelsService.UploadLevelData(
        name = requireNotNull(formParameters["levelName"]),
        description = requireNotNull(formParameters["levelDesc"]),
        version = requireNotNull(formParameters["levelVersion"]?.toIntOrNull()),
        length = requireNotNull(formParameters["levelLength"]?.toIntOrNull()),
        audioTrack = requireNotNull(formParameters["audioTrack"]?.toIntOrNull()),
        gameVersion = gameVersion,
        auto = formParameters["auto"] == "1",
        password = requireNotNull(formParameters["password"]?.toIntOrNull()),
        original = requireNotNull(formParameters["original"]?.toIntOrNull()),
        twoPlayer = formParameters["twoPlayer"] == "1",
        songId = requireNotNull(formParameters["songID"]?.toIntOrNull()),
        objectCount = requireNotNull(formParameters["objects"]?.toIntOrNull()),
        replayString = requireNotNull(formParameters["levelReplay"]),
        capacityString = formParameters["extraString"],
    )

    val levelPath = levelsService.storeLevelData(requireNotNull(formParameters["levelString"]))

    return levelsService.uploadLevel(info, user, levelPath)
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
        throw IllegalArgumentException("invalid secret")
    }

    val gameVersion = min(requireNotNull(formParameters["gameVersion"]?.toIntOrNull()), 19)

    val typeParam = requireNotNull(formParameters["type"]?.toIntOrNull())

    val params = LevelsService.SearchLevelData(
        query = requireNotNull(formParameters["str"]),
        type = LevelsService.SearchLevelType.fromInt(typeParam),
        diff = formParameters["diff"]?.toIntOrNull(),
        len = formParameters["len"]?.toIntOrNull(),
        page = requireNotNull(formParameters["page"]?.toIntOrNull()),
        total = requireNotNull(formParameters["total"]?.toIntOrNull()),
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
    )

    val levels = levelsService.searchLevels(params)

    val levelString = levels.levels.joinToString("|") { level ->
        encodeToGJFormat(level, GJEncoderOptions(additionalEscapes = listOf("|", "#")))
    }
    val songString = levels.songs.joinToString("~:~") { song ->
        encodeToGJFormat(song, GJEncoderOptions(overrideSeparator = "~|~", additionalEscapes = listOf("#", "~:~")))
    }
    val usersString = levels.users.joinToString("|") { (userId, userName, accountId) ->
        val cleanUserName = userName.filterNot { c -> c == '#' || c == '|' }
        "$userId:$cleanUserName:$accountId"
    }

    val total = 10
    val offset = params.page * total

    val pageString = "${levels.count}:$offset:$total"

    return "$levelString#$usersString#$songString#$pageString"
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun downloadLevel(call: RoutingCall, levelsService: LevelsService): String {
    // levelID=%i&inc=%i&extras=%i&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val id = requireNotNull(formParameters["levelID"]?.toIntOrNull())
    val level = levelsService.downloadLevel(id) ?: return "-1"

    return encodeToGJFormat(level, GJEncoderOptions(additionalEscapes = listOf("#")))
}

@OptIn(ExperimentalSerializationApi::class)
suspend fun listMapPacks(call: RoutingCall, levelsService: LevelsService): String {
    // page=%i&gameVersion=19&binaryVersion=25&secret=Wmfd2893gb7
    // page=0&gameVersion=19&isVerify=1&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val gameVersion = requireNotNull(formParameters["gameVersion"]?.toIntOrNull())
    if (gameVersion != 19) {
        return "-1"
    }

    val page = formParameters["page"]?.toIntOrNull()!!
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

fun Application.configureLevels(levelsService: LevelsService) {
    routing {
        authenticate("base") {
            post("/uploadGJLevel19.php") {
                try {
                    val levelId = uploadLevel(call, levelsService) ?: -1
                    call.respondText(levelId.toString())
                } catch (e: IllegalArgumentException) {
                    call.respondText("-1")
                }
            }
        }
        post("/getGJLevels19.php") {
            try {
                val levels = searchLevels(call, levelsService)
                call.respondText(levels)
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/downloadGJLevel19.php") {
            try {
                val level = downloadLevel(call, levelsService)
                call.respondText(level)
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        post("/getGJMapPacks.php") {
            try {
                call.respondText(listMapPacks(call, levelsService))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
    }
}
