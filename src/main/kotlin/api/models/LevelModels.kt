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