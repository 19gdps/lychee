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
import dev.xyze.lychee.gd.models.GJUser
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import dev.xyze.lychee.plugins.*
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.CommentsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.utils.commands.CommandUserInfo
import dev.xyze.lychee.utils.WordFilter
import dev.xyze.lychee.utils.commands.CommandUserError
import io.ktor.server.plugins.origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import org.jooq.lychee.enums.BanTypes
import java.net.InetAddress
import kotlin.io.encoding.Base64

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun searchComments(call: RoutingCall): String {
    // levelID={}&page={}&userID={}&total={}&secret=Wmfd2893gb7
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val levelId = assertGJNonNull(formParameters["levelID"]?.toIntOrNull())
    val page = assertGJNonNull(formParameters["page"]?.toIntOrNull())
    val gameVersion = formParameters["gameVersion"]?.toIntOrNull() ?: 0
    val mode = formParameters["mode"] == "1"
    val count = (formParameters["count"]?.toIntOrNull() ?: 10).coerceIn(1, 100)

    if (!LevelsManager.checkLevelExists(levelId)) {
        throw InvalidGJRequestException()
    }

    val sortType = if (mode) CommentsManager.CommentSearchSort.LIKES
        else CommentsManager.CommentSearchSort.TIMESTAMP

    val records = CommentsManager.advancedSearch(
        CommentsManager.AdvancedSearchParams(
            levels = listOf(levelId),
            page = page,
            total = count,
            sort = sortType,
            excludeHidden = true,
        ),
    )

    val userInfo = call.principal<GJUserPrincipal>()

    val clientIp = withContext(Dispatchers.IO) {
        InetAddress.getByName(call.request.origin.remoteAddress)
    }

    // early 1.9 sends userID for this endpoint and no other auth
    // in this case we will trust userID, as we validate by ip as well
    val userId = userInfo?.userId ?: formParameters["userID"]?.toIntOrNull()
    val potentialComment = if (userId != null && userId != 0)
        CommentsManager.checkEphemeralComment(userId, levelId, clientIp)
    else null

    val items = if (potentialComment != null) listOf(potentialComment) + records.items else records.items
    val totalCount = if (potentialComment != null) records.count + 1 else records.count

    val offset = page * count

    val pageString = "$totalCount:$offset:$count"

    if (gameVersion >= 21) {
        val commentString = items.joinToString("|") { comment ->
            val gjComment = GJComment.fromApiComment(comment, true, true)
            val gjUser = GJUser.fromApiUser(comment.author)

            val commentPart = encodeToGJFormat(gjComment, GJEncoderOptions(additionalEscapes = listOf("#", ":", "|")))
            val userPart = encodeToGJFormat(gjUser, GJEncoderOptions(additionalEscapes = listOf("#", ":", "|"), overrideSeparator = "~"))

            "$commentPart:$userPart"
        }

        return "$commentString#$pageString"
    } else {
        val comments = mutableListOf<GJComment>()
        val users = mutableMapOf<Int, Triple<Int, String, Int>>()

        for (record in items) {
            val comment = GJComment.fromApiComment(record, false, false)

            comments.add(comment)

            if (!users.contains(comment.authorId)) {
                val accountId = record.author.accountId ?: 0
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

        return "$commentString#$usersString#$pageString"
    }
}

@OptIn(ExperimentalSerializationApi::class)
context(_: ApplicationData)
suspend fun searchUserComments(call: RoutingCall): String {
    val formParameters = call.receiveParameters()

    if (formParameters["secret"] != "Wmfd2893gb7") {
        throw InvalidGJRequestException()
    }

    val userId = assertGJNonNull(formParameters["userID"]?.toIntOrNull())
    val page = assertGJNonNull(formParameters["page"]?.toIntOrNull())
    val mode = formParameters["mode"] == "1"
    val total = (formParameters["count"]?.toIntOrNull() ?: 10).coerceIn(1, 100)

    val sortType = if (mode) CommentsManager.CommentSearchSort.LIKES
        else CommentsManager.CommentSearchSort.TIMESTAMP

    val records = CommentsManager.advancedSearch(
        CommentsManager.AdvancedSearchParams(
            users = listOf(userId),
            page = page,
            total = total,
            sort = sortType,
            excludeHidden = true,
        ),
    )

    val offset = page * total

    val pageString = "${records.count}:$offset:$total"

    val commentString = records.items.joinToString("|") { comment ->
        val gjComment = GJComment.fromApiComment(comment, true, false)
        val gjUser = GJUser.fromApiUser(comment.author)

        val commentPart = encodeToGJFormat(gjComment, GJEncoderOptions(additionalEscapes = listOf("#", ":", "|")))
        val userPart = encodeToGJFormat(gjUser, GJEncoderOptions(additionalEscapes = listOf("#", ":", "|"), overrideSeparator = "~"))

        "$commentPart:$userPart"
    }

    return "$commentString#$pageString"
}

context(applicationData: ApplicationData)
suspend fun uploadComment(call: RoutingCall): String {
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

    val userInfo = call.principal<GJUserPrincipal>()!!

    body = if (userInfo.permissions >= 1) {
        WordFilter.clean(body)
    } else {
        WordFilter.filter(body)
    }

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

        try {
            if (CommentsManager.dispatchCommand(body.drop(1), commandInfo)) {
                return if (gameVersion >= 21) {
                    "temp_0_Command executed successfully!"
                } else {
                    "-10"
                }
            }
        } catch (e: CommandUserError) {
            return if (gameVersion >= 21) {
                "temp_5_Command failed, ${e.displayMessage}"
            } else {
                CommentsManager.addEphemeralComment(
                    userInfo.userId,
                    levelId,
                    clientIp,
                    "Your command failed: ${e.displayMessage}\nThis is a temporary comment that only you can see."
                )
                "1"
            }
        }
    }

    if (UsersManager.hasBan(userInfo.userId, BanTypes.COMMENT)) {
        return if (gameVersion >= 21) {
            "temp_3020399"
        } else {
            "-10"
        }
    }

    val response = CommentsManager.uploadComment(levelId, userInfo.userId, body, percent, clientIp)
    return response.toString()
}

context(_: ApplicationData)
suspend fun deleteComment(call: RoutingCall): String {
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

    if (permissions >= 1 || CommentsManager.canDeleteComment(levelId, commentId, user)) {
        ActionsManager.insertCommentDelete(ActionsManager.ActionsUserIdentifier(
            accountId = account,
            userId = user,
            ip = clientIp
        ), commentId)
        CommentsManager.deleteComment(commentId)
        return "1"
    }

    return "-1"
}

context(_: ApplicationData)
fun Application.configureComments() {
    routing {
        authenticate("base", optional = true) {
            post("/getGJComments.php") {
                call.respondText(searchComments(call))
            }
            post("/getGJComments19.php") {
                call.respondText(searchComments(call))
            }
            post("/getGJComments21.php") {
                call.respondText(searchComments(call))
            }
        }
        post("/getGJCommentHistory.php") {
            call.respondText(searchUserComments(call))
        }
        post("/uploadGJAccComment20.php") {
            call.respondText("temp_0_Sorry, but posting account comments is disabled!")
        }
        authenticate("base") {
            post("/uploadGJComment19.php") {
                call.respondText(uploadComment(call))
            }
            post("/uploadGJComment21.php") {
                call.respondText(uploadComment(call))
            }
            post("/deleteGJComment19.php") {
                call.respondText(deleteComment(call))
            }
            post("/deleteGJComment20.php") {
                call.respondText(deleteComment(call))
            }
        }
    }
}
