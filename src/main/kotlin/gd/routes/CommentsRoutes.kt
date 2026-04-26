package dev.xyze.lychee.gd.routes

import dev.xyze.lychee.ApplicationData
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.auth.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.assertGJNonNull
import dev.xyze.lychee.gd.models.GJComment
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.CommentsManager
import dev.xyze.lychee.utils.commands.CommandUserInfo
import dev.xyze.lychee.utils.WordFilter
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import java.net.InetAddress
import kotlin.io.encoding.Base64

@OptIn(ExperimentalSerializationApi::class)
suspend fun searchComments(call: RoutingCall, applicationData: ApplicationData): String {
    // levelID={}&page={}&userID={}&total={}&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val levelId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val page = assertGJNonNull(formParameters["page"]?.toIntOrNull())

    val records = CommentsManager.getComments(levelId, page, applicationData)

    val comments = mutableListOf<GJComment>()
    val users = mutableMapOf<Int, Triple<Int, String, Int>>()

    for (record in records.comments) {
        val comment = GJComment.fromApiComment(record)

        comments.add(comment)

        if (!users.contains(comment.authorId)) {
            val accountId = record.author.account ?: 0
            val userName = record.author.name

            users[comment.authorId] = Triple(comment.authorId, userName, accountId)
        }
    }

    val commentString = comments.joinToString("|") { comment ->
        encodeToGJFormat(comment, GJEncoderOptions(additionalEscapes = listOf("|", "#")))
    }

    val usersString = users.values.joinToString("|") { (userId, userName, accountId) ->
        val cleanUserName = userName.filterNot { c -> c == '#' || c == '|' }
        "$userId:$cleanUserName:$accountId"
    }

    val total = 10
    val offset = page * total

    val pageString = "${records.count}:$offset:$total"

    return "$commentString#$usersString#$pageString"
}

suspend fun uploadComment(call: RoutingCall, applicationData: ApplicationData): String {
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

    if (!applicationData.generalConfig.unregisteredSubmissions && userInfo.accountId == null) {
        throw InvalidGJRequestException()
    }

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

        if (CommentsManager.dispatchCommand(body.drop(1), commandInfo, applicationData)) {
            return if (gameVersion >= 21) {
                "temp_0_Command executed successfully!"
            } else {
                "-10"
            }
        }
    }

    val response = CommentsManager.uploadComment(levelId, userInfo.userId, body, percent, clientIp, applicationData)
    return response.toString()
}

suspend fun deleteComment(call: RoutingCall, applicationData: ApplicationData): String {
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

    if (permissions >= 1 || CommentsManager.canDeleteComment(levelId, commentId, user, applicationData)) {
        ActionsManager.insertCommentDelete(ActionsManager.ActionsUserIdentifier(
            accountId = account,
            userId = user,
            ip = clientIp
        ), commentId, application = applicationData)
        CommentsManager.deleteComment(commentId, applicationData)
        return "1"
    }

    return "-1"
}

fun Application.configureComments(applicationData: ApplicationData) {
    routing {
        post("/getGJComments19.php") {
            call.respondText(searchComments(call, applicationData))
        }
        authenticate("base") {
            post("/uploadGJComment19.php") {
                call.respondText(uploadComment(call, applicationData))
            }
            post("/uploadGJComment21.php") {
                call.respondText(uploadComment(call, applicationData))
            }
            post("/deleteGJComment19.php") {
                call.respondText(deleteComment(call, applicationData))
            }
        }
    }
}
