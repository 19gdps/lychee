package dev.xyze.lychee.api.models

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class ApiUser(
    val name: String,
    val id: Int,
    val deviceId: String? = null,
    val stars: Int,
    val demons: Int,
    val rank: Int = 0,
    val creatorPoints: Int,
    val icon: Int,
    val color: Int,
    val color2: Int,
    val coins: Int,
    val iconType: Int,
    val special: Int,
    val accountId: Int?,
    val created: Instant? = null,
)

@Serializable
data class ApiSearchUsersResponse(
    val users: List<ApiUser>,
    val count: Int,
)

@Serializable
data class ApiStatGain(
    val stars: Int,
    val demons: Int,
    val coins: Int,
    val maxStars: Int,
    val timestamp: Instant,
)

@Serializable
data class ApiBan(
    val type: String,
    val created: Instant,
    val reason: String?,
)

@Serializable
data class BanUserBody(
    val type: String,
    val reason: String? = null,
)
