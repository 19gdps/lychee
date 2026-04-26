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

fun xorDecode(i: String, key: GJXor): String {
    val bytes = Base64.UrlSafe.decode(i)
    val keyBytes = key.value.toByteArray()
    val result = ByteArray(bytes.size)

    for (i in bytes.indices) {
        val keySel = keyBytes[i % keyBytes.size]
        result[i] = (bytes[i].toInt() xor keySel.toInt()).toByte()
    }

    return result.decodeToString()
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

data class GDPSUserAgent(
    val versionMajor: Int,
    val versionMinor: Int,
    val versionPatch: Int,
    val platform: String,
) {
    /**
     * Returns true if the current version is newer than the version in the arguments
     */
    fun newerThan(major: Int, minor: Int, patch: Int): Boolean {
        if (versionMajor > major) return true
        if (versionMinor > minor) return true
        if (versionPatch > patch) return true

        return false
    }

    companion object {
        fun parse(s: String?): GDPSUserAgent? {
            if (s == null) return null

            if (!s.startsWith("1.9 GDPS/")) {
                return null
            }

            val parts = s.removePrefix("1.9 GDPS/").split(" ")
            val versionInfo = parts.getOrNull(0)
                ?.split('.') ?: return null
            val platform = parts.getOrNull(1)
                ?.removeSurrounding("(", ")")
                ?.split(';') ?: return null

            val versionMajor = versionInfo.getOrNull(0)?.toIntOrNull() ?: return null
            val versionMinor = versionInfo.getOrNull(1)?.toIntOrNull() ?: return null
            val versionPatch = versionInfo.getOrNull(2)?.toIntOrNull() ?: return null

            val platformName = platform.firstOrNull() ?: return null

            return GDPSUserAgent(versionMajor, versionMinor, versionPatch, platformName)
        }
    }
}
