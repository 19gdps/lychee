package dev.xyze.lychee.api.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class LevelRow(val total: Int, val unrated: Int, val rated: Int, val featured: Int, val epic: Int)

@Serializable
data class LevelStats(
    val total: LevelRow,
    val na: LevelRow,
    val auto: LevelRow,
    val easy: LevelRow,
    val normal: LevelRow,
    val hard: LevelRow,
    val harder: LevelRow,
    val insane: LevelRow,
    val demon: LevelRow
)

@Serializable
data class AccountStats(
    val users: Int,
    val registered: Int,
    val totalActions: Int,
    val activeThisMonth: Int,
    val activeThisWeek: Int,
)

@Serializable
data class CommentStats(
    val everyone: Int,
    val moderators: Int,
)

@Serializable
data class LeaderboardStats(
    val unbanned: Int,
    val banned: Int,
    val starsCollected: Int,
    val coinsCollected: Int,
    val demonsCompleted: Int,
    val pointsRewarded: Int,
)

@Serializable
enum class ShortStatTypes {
    @SerialName("total_levels")
    TOTAL_LEVELS,
    @SerialName("total_songs")
    TOTAL_SONGS,
    @SerialName("total_comments")
    TOTAL_COMMENTS,
    @SerialName("total_users")
    TOTAL_USERS,
    @SerialName("total_accounts")
    TOTAL_ACCOUNTS,
    @SerialName("stars_collected")
    STARS_COLLECTED,
    @SerialName("demons_collected")
    DEMONS_COLLECTED,
    @SerialName("points_collected")
    POINTS_COLLECTED
}

@Serializable
data class ApiStats(
    val level: LevelStats,
    val account: AccountStats,
    val comment: CommentStats,
    val leaderboard: LeaderboardStats,
)

@Serializable
data class ApiAction(
    @OptIn(ExperimentalUuidApi::class)
    val id: Uuid,
    val onId: Int? = null,
    val type: String,
    val accountId: Int?,
    val userId: Int?,
    val timestamp: Instant,
    val ip: String? = null,
    val value1: JsonElement? = null,
    val value2: JsonElement? = null,
)

@Serializable
data class ApiActionTopRow(
    val username: String,
    val id: Int,
    val permissions: Int,
    val allActions: Int,
    val rateActions: Int,
)

@Serializable
data class ApiTask(
    val name: String,
    val lastExecuted: Instant?,
    val nextExecution: Instant? = null,
)