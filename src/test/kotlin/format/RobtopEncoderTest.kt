package dev.xyze.lychee.format

import dev.xyze.lychee.gd.models.GJSong
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

import kotlinx.serialization.*

@Serializable
internal data class ExampleBasicObject(val v1: String, val v2: Int)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
@GJSeparator(",")
internal data class ExampleAdvancedObject(
    val v1: String,
    @GJIndex(4)
    val v2: Boolean,
    val v3: String
)

@Serializable
internal data class ExampleNullableObject(val v1: String, val v2: Int?, val v3: String?)

internal class RobtopEncoderTest {
    @Test
    @ExperimentalSerializationApi
    fun testBasicEncode() {
        val encoded = encodeToGJFormat(ExampleBasicObject("a", 4))
        assertEquals(encoded, "1:a:2:4")
    }

    @Test
    @ExperimentalSerializationApi
    fun testAdvancedEncode() {
        val encoded = encodeToGJFormat(ExampleAdvancedObject("332", false, "meow"))
        assertEquals(encoded, "1,332,4,0,5,meow")
    }

    @Test
    @ExperimentalSerializationApi
    fun testNullableEncode() {
        val encoded = encodeToGJFormat(ExampleNullableObject("baa3", null, "hi"))
        assertEquals(encoded, "1:baa3:3:hi")
    }

    @Test
    @ExperimentalSerializationApi
    fun testNullStringEncode() {
        val encoded = encodeToGJFormat(ExampleNullableObject("baa3\u0000f", null, "hi"))
        assertEquals(encoded, "1:baa3f:3:hi")
    }

    @Test
    @ExperimentalSerializationApi
    fun testSongEncode() {
        val decoded = encodeToGJFormat(GJSong(
            id = 1,
            title = "Chilled 1",
            artistId = 8,
            artistName = "Recoil",
            size = 0.07f,
            download = "http://audio.ngfiles.com/0/1_newgrounds_consin.mp3",
            youtube = "",
            artistYoutube = null,
            artistApproved = null,
            priority = null,
            ingameSongSource = 2
        ))
        assertEquals(decoded, "1~|~1~|~2~|~Chilled 1~|~3~|~8~|~4~|~Recoil~|~5~|~0.07~|~6~|~~|~10~|~http%3A%2F%2Faudio.ngfiles.com%2F0%2F1_newgrounds_consin.mp3~|~11~|~2")
    }
}
