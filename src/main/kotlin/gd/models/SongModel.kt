package dev.xyze.lychee.gd.models

import dev.xyze.lychee.api.models.ApiSong
import kotlinx.serialization.*
import dev.xyze.lychee.format.*
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.encoding.*
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal class UrlEncodedString : KSerializer<String> {
	override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("dev.xyze.lychee.UrlEncodedString", PrimitiveKind.STRING)
	override fun serialize(encoder: Encoder, value: String) {
		val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.toString())
		encoder.encodeString(encoded)
	}
	override fun deserialize(decoder: Decoder): String {
		val encoded = decoder.decodeString()
		return URLDecoder.decode(encoded, StandardCharsets.UTF_8.toString())
	}
}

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

	@Serializable(with = UrlEncodedString::class)
	val download: String,

	val ingameSongSource: Int = 0,
) {
	companion object {
		fun fromApiSong(song: ApiSong): GJSong {
			return GJSong(
                id = song.id,
                title = song.title,
                artistId = song.artistId,
                artistName = song.artistName,
                size = song.size,
                youtube = song.youtube,
                artistYoutube = song.artistYoutube,
                artistApproved = song.artistApproved,
                priority = song.priority,
                download = song.download,
				ingameSongSource = song.ingameSongSource,
            )
		}
	}
}

