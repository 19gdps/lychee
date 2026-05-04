package dev.xyze.lychee.api.models

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class ApiComment(
    val id: Long,
    val levelId: Int,
    val author: ApiUser,
    val body: String,
    val likes: Int,
    val hidden: Boolean,
    val percent: Int,
    val created: Instant
)
