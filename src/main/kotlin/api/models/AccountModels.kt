package dev.xyze.lychee.api.models

import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class ApiDevice(
    @OptIn(ExperimentalUuidApi::class)
    val id: Uuid,
    val originIp: String,
    val created: Instant,
    val device: String? = null,
)