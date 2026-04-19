package dev.xyze.lychee.api.models

import kotlinx.serialization.Serializable

@Serializable
data class ApiSong(
    val id: Int,
    val title: String,
    val artistId: Int,
    val artistName: String,
    val size: Float,
    val youtube: String?,
    val artistYoutube: String?,
    val artistApproved: Boolean?,
    val priority: Int? = null,
    val download: String
)