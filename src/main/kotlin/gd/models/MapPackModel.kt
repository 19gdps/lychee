package dev.xyze.lychee.gd.models

import kotlinx.serialization.*
import dev.xyze.lychee.format.*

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
)
