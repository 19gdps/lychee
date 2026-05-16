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
    val ingameSongSource: Int,
)

@Serializable
enum class ReuploadErrorCode {
    @SerialName("generic")
    GENERIC,

    @SerialName("fetch_failed")
    FETCH_FAILED,

    @SerialName("reupload_exists")
    REUPLOAD_EXISTS,

    @SerialName("invalid_data")
    INVALID_DATA,

    @SerialName("level_too_recent")
    LEVEL_TOO_RECENT,
}

@Serializable
@SerialName("reupload_failed")
data class ApiReuploadFailedError(val error: ReuploadErrorCode) : ApiError()
