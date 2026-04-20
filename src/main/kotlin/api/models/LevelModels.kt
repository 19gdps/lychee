package dev.xyze.lychee.api.models

import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class LevelRevision(
    @OptIn(ExperimentalUuidApi::class)
    val uuid: Uuid,
    val createdAt: Instant,
    val abandonedSince: Instant?
)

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
data class ApiLevel(
    val id: Int,
    val name: String,
    val description: String,
    val levelData: String? = null,
    val version: Int,
    val author: ApiLevelUser,
    val difficulty: Int,
    val downloads: Int,
    val audioTrack: Int,
    val gameVersion: Int,
    val likes: Int,
    val length: Int,
    val demon: Boolean,
    val stars: Int,
    val rating: Int,
    val auto: Boolean,
    val replay: String? = null,
    val password: Int,
    val uploadDate: Instant?,
    val updateDate: Instant?,
    val originalId: Int,
    val twoPlayer: Boolean,
    val songId: Int? = null,
    val song: ApiSong? = null,
    val capacityString: String? = null,
    val objects: Int,
)

@Serializable
data class ApiSearchLevelsResponse(
    val levels: List<ApiLevel>,
    val total: Int,
)

@Serializable
data class ApiMapPacksResponse(
    val packs: List<ApiMapPack>,
    val count: Int,
)

@Serializable
data class ApiMapPack(
    val packId: Int,
    val packName: String,
    val levels: List<Int>,
    val stars: Int,
    val coins: Int,
    val difficulty: Int,
    val textColor: Int,
    val barColor: Int,
)

@Serializable
data class ApiSend(
    val time: Instant,
    val byAccount: Int,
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
data class ApiSendsResponse(
    val sends: List<ApiSend>,
    val count: Int,
)

@Serializable
data class ApiReport(
    val level: Int,
    val reported: Int,
)

@Serializable
data class ApiReportsResponse(
    val sends: List<ApiReport>,
    val count: Int,
)