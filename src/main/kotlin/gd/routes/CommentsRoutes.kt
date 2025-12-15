package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.services.CommentsService
import kotlinx.serialization.ExperimentalSerializationApi

@OptIn(ExperimentalSerializationApi::class)
suspend fun searchComments(call: RoutingCall, commentsService: CommentsService): String {
    // levelID={}&page={}&userID={}&total={}&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw IllegalArgumentException("invalid secret")
    }

    val levelId = formParameters["levelID"]?.toIntOrNull()!!
    val page = formParameters["page"]?.toIntOrNull()!!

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
        throw IllegalArgumentException("invalid secret")
    }

    val levelId = formParameters["levelID"]?.toIntOrNull()!!
    val body = formParameters["comment"]!!

    val (user, _) = call.principal<GJUserPrincipal>()!!

    commentsService.uploadComment(levelId, user, body)

    return "1"
}

fun Application.configureComments(commentsService: CommentsService) {
    routing {
        post("/getGJComments19.php") {
            try {
                val comments = searchComments(call, commentsService)
                call.respondText(comments)
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
        authenticate("base") {
            post("/uploadGJComment19.php") {
                try {
                    val resp = uploadComment(call, commentsService)
                    call.respondText(resp)
                } catch (e: IllegalArgumentException) {
                    call.respondText("-1")
                }
            }
        }
    }
}
