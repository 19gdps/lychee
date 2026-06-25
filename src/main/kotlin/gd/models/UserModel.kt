package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiUser
import kotlinx.serialization.*
import dev.xyze.lychee.format.*
import kotlin.Int
import kotlin.math.max

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GJUser(
	val userName: String,
	val userId: Int,
	val stars: Int,
	val demons: Int,

	@GJIndex(6)
	val rowRank: Int,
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

	// 2.2
	@GJIndex(18)
	val messageState: Int? = null,
	val friendsState: Int? = null,
	val youtube: String? = null,
	val cube: Int? = null,
	val ship: Int? = null,
	val ball: Int? = null,
	val ufo: Int? = null,
	val wave: Int? = null,
	val robot: Int? = null,

	@GJIndex(29)
	val registered: Boolean? = null,
	val globalRank: Int? = null,

	@GJIndex(43)
	val spider: Int? = null,
	val twitter: String? = null,
	val twitch: String? = null,
	val diamonds: Int? = null,
	val explosion: Int? = null,
	val modBadge: Int? = null,
	val commentHistoryState: Int? = null,
	val color3: Int? = null,

	@GJIndex(52)
	val moons: Int? = null,
	val swing: Int? = null,
	val jetpack: Int? = null,
) {
	companion object {
		fun fromApiUser(user: ApiUser) = GJUser(
            userName = user.name,
            userId = user.id,
            stars = user.stars,
            demons = user.demons,
			rowRank = user.rank,
            deviceId = user.deviceId,
            creatorPoints = user.creatorPoints,
            icon = user.icon,
            color = user.color,
            color2 = user.color2,
            coins = user.coins,
            iconType = user.iconType,
            special = user.special,
            accountId = user.accountId,
			messageState = 2,
			friendsState = 1,
			youtube = user.youtube,
			cube = user.cube,
			ship = user.ship,
			ball = user.ball,
			ufo = user.ufo,
			wave = user.wave,
			robot = user.robot,
			registered = user.accountId != null,
			globalRank = user.globalRank,
			spider = user.spider,
			twitter = user.twitter,
			twitch = user.twitch,
			diamonds = user.diamonds,
			explosion = user.explosion,
			modBadge = max(user.permissionLevel ?: 0, 2),
			commentHistoryState = 0,
			color3 = user.color3,
			swing = user.swing,
			jetpack = user.jetpack,
			moons = 0,
        )
	}
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GJUserLegacy(
	val userName: String,
	val userId: Int,
	val stars: Int,
	val demons: Int,

	@GJIndex(6)
	val rowRank: Int,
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

	// 2.2
	@GJIndex(18)
	val badges: Int? = null,
	val nameColor: String? = null,
) {
	companion object {
		fun fromApiUser(user: ApiUser) = GJUserLegacy(
			userName = user.name,
			userId = user.id,
			stars = user.stars,
			demons = user.demons,
			rowRank = user.rank,
			deviceId = user.deviceId,
			creatorPoints = user.creatorPoints,
			icon = user.icon,
			color = user.color,
			color2 = user.color2,
			coins = user.coins,
			iconType = user.iconType,
			special = user.special,
			accountId = user.accountId,
			badges = mapPermissionLevel(user.permissionLevel ?: 0),
		)
	}
}
