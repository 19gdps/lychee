package dev.xyze.lychee.api.models

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class ApiUser(
    val name: String,
    val id: Int,
    val deviceId: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val stars: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val demons: Int = 0,
    val rank: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val creatorPoints: Int = 0,
    val icon: Int,
    val color: Int,
    val color2: Int,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val coins: Int = 0,
    val iconType: Int,
    val special: Int,
    val accountId: Int?,
    val created: Instant? = null,

    val youtube: String? = null,
    val cube: Int? = null,
    val ship: Int? = null,
    val ball: Int? = null,
    val ufo: Int? = null,
    val wave: Int? = null,
    val robot: Int? = null,
    val globalRank: Int? = null,
    val spider: Int? = null,
    val twitter: String? = null,
    val twitch: String? = null,
    val diamonds: Int? = null,
    val explosion: Int? = null,
    val permissionLevel: Int? = null,
    val color3: Int? = null,
    val swing: Int? = null,
    val jetpack: Int? = null,
)

@Serializable
data class ApiStatGain(
    @OptIn(ExperimentalUuidApi::class)
    val id: Uuid,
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
