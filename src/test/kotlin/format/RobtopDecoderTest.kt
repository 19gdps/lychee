package dev.xyze.lychee.format

import dev.xyze.lychee.gd.models.GJSong
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

import kotlinx.serialization.*

internal class RobtopDecoderTest {
    @Test
    @ExperimentalSerializationApi
    fun testBasicDecode() {
        val decoded = decodeFromGJFormat<ExampleBasicObject>("1:a:2:4")

        assertEquals(decoded, ExampleBasicObject("a", 4))
    }

    @Test
    @ExperimentalSerializationApi
    fun testAdvancedDecode() {
        val decoded = decodeFromGJFormat<ExampleAdvancedObject>("1,332,4,0,5,meow")
        assertEquals(decoded, ExampleAdvancedObject("332", false, "meow"))
    }

    @Test
    @ExperimentalSerializationApi
    fun testNullableDecode() {
        val decoded = decodeFromGJFormat<ExampleNullableObject>("1:baa3:3:hi")
        assertEquals(decoded, ExampleNullableObject("baa3", null, "hi"))
    }

    @Test
    @ExperimentalSerializationApi
    fun testSongDecode() {
        val decoded = decodeFromGJFormat<GJSong>("1~|~1~|~2~|~Chilled 1~|~3~|~8~|~4~|~Recoil~|~5~|~0.07~|~6~|~~|~10~|~http%3A%2F%2Faudio.ngfiles.com%2F0%2F1_newgrounds_consin.mp3~|~16~|~~|~7~|~~|~11~|~2~|~12~|~~|~13~|~~|~14~|~0")
        assertEquals(decoded, GJSong(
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
    }
}
