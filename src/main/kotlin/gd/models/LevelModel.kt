package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiLevel
import kotlinx.serialization.*
import dev.xyze.lychee.format.*
import dev.xyze.lychee.gd.GJXor
import dev.xyze.lychee.gd.xorCipher
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private fun formatDate(time: Instant, forwardsCompat: Boolean = false): String {
	val fmt = if (forwardsCompat)
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")
			.withZone(ZoneId.of("UTC"))
	else
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH,mm,ss")
			.withZone(ZoneId.of("UTC"))

	return fmt.format(time.toJavaInstant())
}

const val USE_ACHIEVEMENT_VALS = true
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
	val auto: Boolean,
	val replay: String?,
	val password: String,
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

			val password = if (forwardsCompat)
				xorCipher(level.password.toString(), GJXor.PASSWORD)
			else
				level.password.toString()

			return GJLevel(
                id = level.id,
                name = level.name,
                description = if (forwardsCompat)
					Base64.UrlSafe.encode(level.description.encodeToByteArray())
				else
					level.description,
                levelData = level.levelData,
                version = level.version,
                authorId = level.author.id,
                difficultyCount = 10,
                difficultySum = chosenDifficulty * 10,
                downloads = downloads,
                audioTrack = level.audioTrack,
                gameVersion = level.gameVersion,
                likes = likes,
                length = level.length,
                demon = level.demon,
                stars = level.stars,
                featureScore = featureScore,
                auto = level.auto,
                replay = level.replay,
                password = password,
                uploadDate = level.uploadDate?.let { formatDate(it, forwardsCompat) },
                updateDate = level.updateDate?.let { formatDate(it, forwardsCompat) },
                originalId = level.originalId,
                twoPlayer = level.twoPlayer,
                songId = level.songId ?: 0,
                capacityString = level.capacityString,
                epic = epic,
                objects = level.objects
            )
		}
	}
}
