package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiMapPack
import kotlinx.serialization.*
import dev.xyze.lychee.format.*

private fun toColorComponents(x: Int): String {
	val r = (x shr 16) and 0xFF
	val g = (x shr 8) and 0xFF
	val b = x and 0xFF
	return "$r,$g,$b"
}

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GJMapPack(
	val packId: Int,
	val packName: String,
	val levels: String,
	val stars: Int,
	val coins: Int,
	val difficulty: Int,
	val textColor: String,
	val barColor: String,
) {
	companion object {
		fun fromApiPack(p: ApiMapPack) = GJMapPack(
            packId = p.packId,
            packName = p.packName,
            levels = p.levels.joinToString(","),
            stars = p.stars,
            coins = p.coins,
            difficulty = p.difficulty,
            textColor = toColorComponents(p.textColor),
            barColor = toColorComponents(p.barColor)
        )
	}
}
