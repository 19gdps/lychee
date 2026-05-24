package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.GJSong
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.managers.SongsManager
import kotlinx.serialization.ExperimentalSerializationApi

@OptIn(ExperimentalSerializationApi::class)
suspend fun getSongInfo(call: RoutingCall, applicationData: ApplicationData): String {
    // songID=%i&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val songId = assertGJNonNull(formParameters["songID"]?.toIntOrNull())
    val song = SongsManager.getSong(songId, applicationData) ?: throw GJError(-1)

    return encodeToGJFormat(
        GJSong.fromApiSong(song),
        GJEncoderOptions(overrideSeparator = "~|~")
    )
}

fun Application.configureSongs(applicationData: ApplicationData) {
    routing {
        post("/getGJSongInfo.php") {
            call.respondText(getSongInfo(call, applicationData))
        }
        post("/getCustomContentURL.php") {
            val contentUrl = assertGJNonNull(applicationData.generalConfig.contentUrl)
            call.respondText(contentUrl)
        }
    }
}
