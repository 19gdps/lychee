package dev.xyze.lychee.gd.models

import kotlinx.serialization.*
import dev.xyze.lychee.format.*

@Serializable
@OptIn(ExperimentalSerializationApi::class)
@GJSeparator("~|~")
data class GJSong(
	val id: Int,
	val title: String,
	val artistId: Int,
	val artistName: String,
	val size: Float,
	val youtube: String?,
	val artistYoutube: String?,
	val artistApproved: Boolean?,
	val priority: Int?,
	val download: String
)
