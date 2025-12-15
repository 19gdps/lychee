package dev.xyze.lychee.gd.models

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
)
