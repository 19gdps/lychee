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