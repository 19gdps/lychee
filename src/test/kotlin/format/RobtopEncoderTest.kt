package dev.xyze.lychee.format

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
}
