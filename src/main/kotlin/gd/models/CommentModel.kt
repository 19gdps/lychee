package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiComment
import kotlinx.serialization.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.formatDate
import kotlin.io.encoding.Base64
import kotlin.math.min

private fun mapPermissionLevel(level: Int) = when (level) {
    1 -> 1 shl 14
    2 -> 1 shl 15
    else -> 0
}

const val MOD_CHAT_COLOR = "200,255,200"
const val ADMIN_CHAT_COLOR = "75,255,75"
const val OWNER_CHAT_COLOR = "50,255,255"

@Serializable
@OptIn(ExperimentalSerializationApi::class)
@GJSeparator("~")
data class GJComment(
    val levelId: Int,
    val comment: String,
    val authorId: Int,
    val likes: Int,

    @GJIndex(6)
    val id: Long,
    val hidden: Boolean,
    val authorAccountId: Int,

    val age: String?,
    val percent: Int?,
    val modBadge: Int = 0,
    val chatColor: String? = null,
) {
    companion object {
        fun fromApiComment(comment: ApiComment, forwardsCompat: Boolean, hideLevel: Boolean) = GJComment(
            levelId = if (!hideLevel) comment.levelId else 0,
            comment = if (forwardsCompat)
                Base64.UrlSafe.encode(comment.body.encodeToByteArray())
            else
                comment.body,
            authorId = comment.author.id,
            likes = comment.likes,
            id = comment.id,
            hidden = comment.hidden,
            authorAccountId = comment.author.accountId ?: 0,
            percent = comment.percent,
            age = formatDate(comment.created),
            modBadge = if (forwardsCompat)
                min(comment.author.permissionLevel ?: 0, 2)
            else
                mapPermissionLevel(comment.author.permissionLevel ?: 0),
            chatColor = if (forwardsCompat)
                when (comment.author.permissionLevel) {
                    1 -> MOD_CHAT_COLOR
                    2 -> ADMIN_CHAT_COLOR
                    3 -> OWNER_CHAT_COLOR
                    else -> null
                }
            else null
        )
    }
}
