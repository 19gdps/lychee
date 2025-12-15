package dev.xyze.lychee.gd.models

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
    val id: Int,
    val hidden: Boolean,
    val authorAccountId: Int,
)
