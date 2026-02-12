package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.services.SongsService
import kotlinx.serialization.ExperimentalSerializationApi

@OptIn(ExperimentalSerializationApi::class)
suspend fun getSongInfo(call: RoutingCall, songsService: SongsService): String {
    // songID=%i&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val songId = formParameters["songID"]?.toIntOrNull()!!
    val song = songsService.getSong(songId) ?: return "-1"

    return encodeToGJFormat(song, GJEncoderOptions(overrideSeparator = "~|~"))
}

fun Application.configureSongs(songsService: SongsService) {
    routing {
        post("/getGJSongInfo.php") {
            try {
                call.respondText(getSongInfo(call, songsService))
            } catch (e: IllegalArgumentException) {
                e.printStackTrace()
                call.respondText("-1")
            }
        }
    }
}
