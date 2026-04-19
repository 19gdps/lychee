package dev.xyze.lychee.gd.models

import kotlinx.serialization.*
import dev.xyze.lychee.format.*

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class GJLevel(
	val id: Int,
	val name: String,
	val description: String,
	val levelData: String?,
	val version: Int,
	val authorId: Int,

	@GJIndex(8)
	val difficultyCount: Int,
	val difficultySum: Int,
	val downloads: Int,

	@GJIndex(12)
	val audioTrack: Int,
	val gameVersion: Int,
	val likes: Int,
	val length: Int,

	@GJIndex(17)
	val demon: Boolean,
	val stars: Int,
	val featureScore: Int,

	@GJIndex(25)
	val auto: Boolean,
	val replay: String?,
	val password: Int,
	val uploadDate: String?,
	val updateDate: String?,
	val originalId: Int,
	val twoPlayer: Boolean,

	@GJIndex(35)
	val songId: Int,
	val capacityString: String?,

	@GJIndex(42)
	val epic: Int,

	@GJIndex(45)
	val objects: Int,
)
