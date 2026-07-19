package dev.xyze.lychee.api.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class PointShareUser(
    val name: String,
    val id: Int
)

@Serializable
data class PointShare(
    val id: Int,
    val creatorName: String,
    val creatorId: Int,
    val shares: List<PointShareUser>,
)

@Serializable
data class ApiLevelUser(
    val id: Int,
    val name: String,
    val account: Int?,
)

@Serializable
data class ApiLevelData(
    @OptIn(ExperimentalUuidApi::class)
    val uuid: Uuid,
    val createdAt: Instant? = null,
    val abandonedSince: Instant? = null,
    val name: String,
    val version: Int,
    val description: String,
    val levelString: String? = null,
    val audioTrack: Int,
    val gameVersion: Int,
    val length: Int,
    val replay: String? = null,
    val password: Int,
    val originalId: Int,
    val twoPlayer: Boolean,
    val songId: Int?,
    val song: ApiSong? = null,
    val capacityString: String? = null,
    val objects: Int,
)

@Serializable
data class ApiLevel(
    val id: Int,
    val author: ApiLevelUser,
    val difficulty: Int,
    val downloads: Int,
    val likes: Int,
    val demon: Boolean,
    val stars: Int,
    val rating: Int,
    val auto: Boolean,
    val uploadDate: Instant? = null,
    val revisions: List<ApiLevelData>,
)

@Serializable
data class ApiMapPack(
    val id: Int,
    val name: String,
    val levels: List<Int>,
    val stars: Int,
    val coins: Int,
    val difficulty: Int,
    val textColor: Int,
    val barColor: Int,
)

@Serializable
data class ApiSend(
    @OptIn(ExperimentalUuidApi::class)
    val id: Uuid,
    val time: Instant,
    val byUserId: Int,
    val byUsername: String,
    val level: Int,
    val difficulty: Int,
    val demon: Boolean,
    val auto: Boolean,
    val stars: Int,
    val rating: Int,
    val reason: String?,
)

@Serializable
data class ApiReport(
    val level: Int,
    val reported: Int,
)

@Serializable
data class GJDifficultyValues(
    val difficulty: Int,
    val demon: Boolean,
    val auto: Boolean,
)

@Serializable
enum class DifficultyType(val description: String) {
    @SerialName("na")
    NA("na"),
    @SerialName("auto")
    AUTO("auto"),
    @SerialName("easy")
    EASY("easy"),
    @SerialName("normal")
    NORMAL("normal"),
    @SerialName("hard")
    HARD("hard"),
    @SerialName("harder")
    HARDER("harder"),
    @SerialName("insane")
    INSANE("insane"),
    @SerialName("demon")
    DEMON("demon");

    companion object {
        fun fromString(s: String): DifficultyType? = DifficultyType.entries.find { it.description == s }

        fun fromGJValues(diff: Int, demon: Boolean, auto: Boolean) =
            if (demon) DEMON
            else if (auto) AUTO
            else when (diff) {
                1 -> EASY
                2 -> NORMAL
                3 -> HARD
                4 -> HARDER
                5 -> INSANE
                else -> NA
            }
    }

    fun toGJValues(): GJDifficultyValues = when (this) {
        NA -> GJDifficultyValues(0, demon = false, auto = false)
        EASY -> GJDifficultyValues(1, demon = false, auto = false)
        NORMAL -> GJDifficultyValues(2, demon = false, auto = false)
        HARD -> GJDifficultyValues(3, demon = false, auto = false)
        HARDER -> GJDifficultyValues(4, demon = false, auto = false)
        INSANE -> GJDifficultyValues(5, demon = false, auto = false)
        DEMON -> GJDifficultyValues(5, demon = true, auto = false)
        AUTO -> GJDifficultyValues(1, demon = false, auto = true)
    }
}

@Serializable
enum class LengthType {
    @SerialName("tiny")
    TINY,
    @SerialName("short")
    SHORT,
    @SerialName("medium")
    MEDIUM,
    @SerialName("long")
    LONG,
    @SerialName("extra_long")
    EXTRA_LONG;

    companion object {
        fun fromGJValue(value: Int) = when (value) {
            0 -> TINY
            1 -> SHORT
            2 -> MEDIUM
            3 -> LONG
            4 -> EXTRA_LONG
            else -> EXTRA_LONG
        }
    }

    fun toGJValue() = when (this) {
        TINY -> 0
        SHORT -> 1
        MEDIUM -> 2
        LONG -> 3
        EXTRA_LONG -> 4
    }
}

@Serializable
enum class AdvancedLevelSort {
    @SerialName("rated")
    RATED,
    @SerialName("uploaded")
    UPLOADED,
    @SerialName("downloads")
    DOWNLOADS,
    @SerialName("likes")
    LIKES,
    @SerialName("reported")
    REPORTED,
    @SerialName("sent")
    SENT,
    @SerialName("updated")
    UPDATED,
    @SerialName("by_list")
    BY_LIST,
    @SerialName("random")
    RANDOM,
}
