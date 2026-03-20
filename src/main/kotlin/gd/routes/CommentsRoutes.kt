package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.services.CommentsService
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import java.net.InetAddress

@OptIn(ExperimentalSerializationApi::class)
suspend fun searchComments(call: RoutingCall, commentsService: CommentsService): String {
    // levelID={}&page={}&userID={}&total={}&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val levelId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val page = assertGJNonNull(formParameters["page"]?.toIntOrNull())

    val comments = commentsService.getComments(levelId, page)

    val commentString = comments.comments.joinToString("|") { comment ->
        encodeToGJFormat(comment, GJEncoderOptions(additionalEscapes = listOf("|", "#")))
    }

    val usersString = comments.users.joinToString("|") { (userId, userName, accountId) ->
        val cleanUserName = userName.filterNot { c -> c == '#' || c == '|' }
        "$userId:$cleanUserName:$accountId"
    }

    val total = 10
    val offset = page * total

    val pageString = "${comments.count}:$offset:$total"

    return "$commentString#$usersString#$pageString"
}

suspend fun uploadComment(call: RoutingCall, commentsService: CommentsService): String {
    // udid=%s&accountID=%i&userName=%s&levelID=%i&comment=%s&secret=%s
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val levelId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val body = assertGJNonNull(formParameters["comment"])

    val (user, _) = assertGJNonNull(call.principal<GJUserPrincipal>())

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    val response = commentsService.uploadComment(levelId, user, body, clientIp)
    return response.toString()
}

fun Application.configureComments(commentsService: CommentsService) {
    routing {
        post("/getGJComments19.php") {
            call.respondText(searchComments(call, commentsService))
        }
        authenticate("base") {
            post("/uploadGJComment19.php") {
                call.respondText(uploadComment(call, commentsService))
            }
        }
    }
}
