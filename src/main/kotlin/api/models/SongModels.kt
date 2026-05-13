package dev.xyze.lychee.api.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ApiSong(
    val id: Int,
    val title: String,
    val artistId: Int,
    val artistName: String,
    val size: Float,
    val youtube: String? = null,
    val artistYoutube: String? = null,
    val artistApproved: Boolean? = null,
    val priority: Int? = null,
    val download: String,
    val ingameSongSource: Int = 0,
)

@Serializable
@SerialName("reupload_failed")
data class ApiSongReuploadFailedError(val error: Int) : ApiError()
