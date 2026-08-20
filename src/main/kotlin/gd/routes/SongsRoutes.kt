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
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import kotlinx.serialization.ExperimentalSerializationApi

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun getSongInfo(call: RoutingCall): String {
    // songID=%i&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val songId = assertGJNonNull(formParameters["songID"]?.toIntOrNull())
    val song = SongsManager.getSong(songId) ?: throw GJError(-1)

    return encodeToGJFormat(
        GJSong.fromApiSong(song),
        GJEncoderOptions(overrideSeparator = "~|~")
    )
}

context(applicationData: ApplicationData)
fun Application.configureSongs() {
    routing {
        rateLimit(RateLimitName("fetch")) {
            post("/getGJSongInfo.php") {
                call.respondText(getSongInfo(call))
            }
        }
        post("/getCustomContentURL.php") {
            val contentUrl = assertGJNonNull(applicationData.generalConfig.contentUrl)
            call.respondText(contentUrl)
        }
    }
}
