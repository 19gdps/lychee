package dev.xyze.lychee.format

import dev.xyze.lychee.gd.models.GJSong
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

import kotlinx.serialization.*

internal class RobtopDecoderTest {
    @Test
    @ExperimentalSerializationApi
    fun `basic decode`() {
        val decoded = decodeFromGJFormat<ExampleBasicObject>("1:a:2:4")

        assertEquals(ExampleBasicObject("a", 4), decoded)
    }

    @Test
    @ExperimentalSerializationApi
    fun `advanced decode (separator and gaps in keys)`() {
        val decoded = decodeFromGJFormat<ExampleAdvancedObject>("1,332,4,0,5,meow")
        assertEquals(ExampleAdvancedObject("332", false, "meow"), decoded)
    }

    @Test
    @ExperimentalSerializationApi
    fun `nullable decode`() {
        val decoded = decodeFromGJFormat<ExampleNullableObject>("1:baa3:3:hi")
        assertEquals(ExampleNullableObject("baa3", null, "hi"), decoded)
    }

    @Test
    @ExperimentalSerializationApi
    fun `song decode`() {
        val decoded = decodeFromGJFormat<GJSong>("1~|~1~|~2~|~Chilled 1~|~3~|~8~|~4~|~Recoil~|~5~|~0.07~|~6~|~~|~10~|~https%3A%2F%2Faudio.ngfiles.com%2F0%2F1_newgrounds_consin.mp3~|~16~|~~|~7~|~~|~11~|~2~|~12~|~~|~13~|~~|~14~|~0")
        assertEquals(GJSong(
            id = 1,
            title = "Chilled 1",
            artistId = 8,
            artistName = "Recoil",
            size = 0.07f,
            download = "https://audio.ngfiles.com/0/1_newgrounds_consin.mp3",
            youtube = "",
            artistYoutube = "",
            artistApproved = null,
            priority = null,
            ingameSongSource = 2
        ), decoded)
    }

    @Test
    @ExperimentalSerializationApi
    fun `song decode with default`() {
        val decoded = decodeFromGJFormat<GJSong>("1~|~1623778~|~2~|~F-777 - Dark Dragon Fire 2~|~3~|~286~|~4~|~F-777~|~5~|~7.03~|~6~|~~|~10~|~https%3A%2F%2Faudio.ngfiles.com%2F1623000%2F1623778_F-777---Dark-Dragon-Fire-2.mp3%3Ff1789999635~|~16~|~~|~7~|~UC6MNIegxWVDe6tOjL92QkUw~|~8~|~0~|~18~|~286,5,,https%3A%2F%2Fjessevalentinemusic.bandcamp.com;286,1,,https%3A%2F%2Fwww.youtube.com%2Fchannel%2FUC6MNIegxWVDe6tOjL92QkUw")
        assertEquals(GJSong(
            id = 1623778,
            title = "F-777 - Dark Dragon Fire 2",
            artistId = 286,
            artistName = "F-777",
            size = 7.03f,
            download = "https://audio.ngfiles.com/1623000/1623778_F-777---Dark-Dragon-Fire-2.mp3?f1789999635",
            youtube = "",
            artistYoutube = "UC6MNIegxWVDe6tOjL92QkUw",
            artistApproved = false,
            priority = null,
            ingameSongSource = 0
        ), decoded)
    }

    @Test
    @ExperimentalSerializationApi
    fun `song decode with unknown fields`() {
        val decoded = decodeFromGJFormat<GJSong>("1~|~10012989~|~2~|~whatdoyousee~|~3~|~10004849~|~4~|~Glitch Cat~|~5~|~2.38~|~6~|~~|~10~|~https%3A%2F%2Fncs.io%2Fwhatdoyousee?utm_source=gd&utm_medium=referral&utm_campaign=gd~|~16~|~~|~7~|~~|~11~|~1~|~12~|~10004958~|~13~|~1~|~14~|~25")
        assertEquals(10012989, decoded.id)
    }

    @Test
    @ExperimentalSerializationApi
    fun `decode with unknown fields`() {
        val decoded = decodeFromGJFormat<ExampleBasicObject>("1:a:2:4:3:1:4:6")

        assertEquals(ExampleBasicObject("a", 4), decoded)
    }

    @Test
    @ExperimentalSerializationApi
    fun `decode with unknown and uneven fields`() {
        val decoded = decodeFromGJFormat<ExampleBasicObject>("1:a:2:4:3:1:4:")

        assertEquals(ExampleBasicObject("a", 4), decoded)
    }
}
