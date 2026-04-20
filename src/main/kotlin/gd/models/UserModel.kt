package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiUser
import kotlinx.serialization.*
import dev.xyze.lychee.format.*

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GJUser(
	val userName: String,
	val userId: Int,
	val stars: Int,
	val demons: Int,

	@GJIndex(6)
	val rank: Int,
	val deviceId: String?,
	val creatorPoints: Int,
	val icon: Int,
	val color: Int,
	val color2: Int,

	@GJIndex(13)
	val coins: Int,
	val iconType: Int,
	val special: Int,
	val accountId: Int?,
) {
	companion object {
		fun fromApiUser(user: ApiUser) = GJUser(
            userName = user.name,
            userId = user.id,
            stars = user.stars,
            demons = user.demons,
            rank = user.rank,
            deviceId = user.deviceId,
            creatorPoints = user.creatorPoints,
            icon = user.icon,
            color = user.color,
            color2 = user.color2,
            coins = user.coins,
            iconType = user.iconType,
            special = user.special,
            accountId = user.accountId
        )
}}
