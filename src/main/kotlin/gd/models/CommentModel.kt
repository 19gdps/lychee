package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiComment
import kotlinx.serialization.*
import dev.xyze.lychee.format.*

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
) {
    companion object {
        fun fromApiComment(comment: ApiComment) = GJComment(
            levelId = comment.levelId,
            comment = comment.body,
            authorId = comment.author.id,
            likes = comment.likes,
            id = comment.id,
            hidden = comment.hidden,
            authorAccountId = comment.author.account ?: 0
        )
    }
}
