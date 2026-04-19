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
import dev.xyze.lychee.services.ActionsService
import dev.xyze.lychee.services.CommentsService
import dev.xyze.lychee.utils.CommandUserInfo
import dev.xyze.lychee.utils.WordFilter
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import java.net.InetAddress
import kotlin.io.encoding.Base64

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
    val percent = formParameters["percent"]?.toIntOrNull() ?: 0

    var body = assertGJNonNull(formParameters["comment"])

    val gameVersion = formParameters["gameVersion"]?.toIntOrNull() ?: 0
    if (gameVersion >= 20) {
        body = Base64.UrlSafe.decode(body).decodeToString()
    }

    body = WordFilter.filter(body)

    val userInfo = call.principal<GJUserPrincipal>()!!

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    if (userInfo.accountId != null && body.startsWith('!')) {
        val commandInfo = CommandUserInfo(
            levelId,
            userInfo.userId,
            userInfo.accountId,
            userInfo.permissions,
            clientIp
        )

        if (commentsService.dispatchCommand(body.drop(1), commandInfo)) {
            return if (gameVersion >= 21) {
                "temp_0_Command executed successfully!"
            } else {
                "-10"
            }
        }
    }

    if (userInfo.permissions >= 1) {
        body = "<cg>$body</c>"
    }

    val response = commentsService.uploadComment(levelId, userInfo.userId, body, percent, clientIp)
    return response.toString()
}

suspend fun deleteComment(call: RoutingCall, commentsService: CommentsService, actionsService: ActionsService): String {
    // udid={}&accountID={}&commentID={}&levelID={}&secret=Wmfd2893gb7

    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val (user, account, permissions) = call.principal<GJUserPrincipal>()!!

    val commentId = assertGJNonNull(formParameters["commentID"]?.toLongOrNull())
    val levelId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    if (permissions > 1 || commentsService.canDeleteComment(levelId, commentId, user)) {
        actionsService.insertCommentDelete(ActionsService.ActionsUserIdentifier(
            accountId = account,
            userId = user,
            ip = clientIp
        ), commentId)
        commentsService.deleteComment(levelId, commentId)
        return "1"
    }

    return "-1"
}

fun Application.configureComments(commentsService: CommentsService, actionsService: ActionsService) {
    routing {
        post("/getGJComments19.php") {
            call.respondText(searchComments(call, commentsService))
        }
        authenticate("base") {
            post("/uploadGJComment19.php") {
                call.respondText(uploadComment(call, commentsService))
            }
            post("/uploadGJComment21.php") {
                call.respondText(uploadComment(call, commentsService))
            }
            post("/deleteGJComment19.php") {
                call.respondText(deleteComment(call, commentsService, actionsService))
            }
        }
    }
}
