package dev.xyze.lychee.gd

import dev.xyze.lychee.gd.models.InvalidGJRequestException
import java.security.MessageDigest
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import kotlin.time.toJavaInstant

fun <T> assertGJNonNull(value: T?) : T = value ?: throw InvalidGJRequestException()

enum class GJSalt(val value: String) {
    LEVELS("xI25fpAapCQg"),
    GJP2("mI29fmAnxgTs");
}

fun gjHashWithSalt(i: String, salt: GJSalt): String {
    val salted = i + salt.value
    val bytes = salted.toByteArray()

    return MessageDigest.getInstance("SHA-1")
        .digest(bytes)
        .toHexString()
}

enum class GJXor(val value: String) {
    PASSWORD("26364");
}

fun xorCipher(i: String, key: GJXor): String {
    val bytes = i.toByteArray()
    val keyBytes = key.value.toByteArray()
    val result = ByteArray(bytes.size)

    for (i in bytes.indices) {
        val keySel = keyBytes[i % keyBytes.size]
        result[i] = (bytes[i].toInt() xor keySel.toInt()).toByte()
    }

    return Base64.UrlSafe.encode(result)
}

fun formatDate(time: Instant, commaSeparator: Boolean = false): String {
    val fmt = if (!commaSeparator)
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")
            .withZone(ZoneId.of("UTC"))
    else
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH,mm,ss")
            .withZone(ZoneId.of("UTC"))

    return fmt.format(time.toJavaInstant())
}