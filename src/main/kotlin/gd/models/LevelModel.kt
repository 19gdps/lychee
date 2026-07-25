package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiLevel
import kotlinx.serialization.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.GJXor
import dev.xyze.lychee.gd.formatDate
import dev.xyze.lychee.gd.xorCipher
import kotlin.io.encoding.Base64

const val USE_ACHIEVEMENT_VALS = false
const val EPIC_FEATURE_SCORE = 184594917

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
	val auto: Boolean = false,
	val replay: String?,
	val password: String?,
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

	@GJIndex(62)
	val uploadTimestamp: Long? = null,
	val updateTimestamp: Long? = null,
) {
	companion object {
		fun fromApiLevel(level: ApiLevel, forwardsCompat: Boolean = false): GJLevel {
			val baseRating = level.rating
			val chosenDifficulty = level.difficulty
			val epic = if (baseRating >= 2) 1 else 0
			val featureScore = if (epic > 0) EPIC_FEATURE_SCORE else baseRating

			val likes = if (USE_ACHIEVEMENT_VALS) level.likes + 100
				else level.likes

			val downloads = if (USE_ACHIEVEMENT_VALS) level.downloads + 300
				else level.downloads

			val levelData = level.revisions.first()

			val password = if (forwardsCompat)
				xorCipher(levelData.password.toString(), GJXor.PASSWORD)
			else
				levelData.password.toString()

			return GJLevel(
                id = level.id,
                name = levelData.name,
                description = if (forwardsCompat)
					Base64.UrlSafe.encode(levelData.description.encodeToByteArray())
				else
					levelData.description,
                levelData = levelData.levelString,
                version = levelData.version,
                authorId = level.author.id,
                difficultyCount = 10,
                difficultySum = chosenDifficulty * 10,
                downloads = downloads,
                audioTrack = levelData.audioTrack,
                gameVersion = levelData.gameVersion,
                likes = likes,
                length = levelData.length,
                demon = level.demon,
                stars = level.stars,
                featureScore = featureScore,
                auto = level.auto,
                replay = levelData.replay,
                password = password,
                uploadDate = level.uploadDate?.let { formatDate(it, !forwardsCompat) },
                updateDate = levelData.createdAt?.let { formatDate(it, !forwardsCompat) },
                originalId = levelData.originalId,
                twoPlayer = levelData.twoPlayer,
                songId = levelData.songId ?: 0,
                capacityString = levelData.capacityString,
                epic = epic,
                objects = levelData.objects,
				uploadTimestamp = level.uploadDate?.epochSeconds,
				updateTimestamp = levelData.createdAt?.epochSeconds,
            )
		}
	}
}
