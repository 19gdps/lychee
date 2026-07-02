package dev.xyze.lychee.format

import kotlinx.serialization.*
import kotlinx.serialization.encoding.*
import kotlinx.serialization.modules.*
import kotlinx.serialization.descriptors.*

data class GJEncoderOptions(
    val overrideSeparator: String? = null,
    val additionalEscapes: List<String>? = null
)

@ExperimentalSerializationApi
class RobtopEncoder(val options: GJEncoderOptions? = null) : AbstractEncoder() {
    private val out: StringBuilder = StringBuilder()
    private var separator: String = ":"
    private var elementIndex = 0

    override val serializersModule: SerializersModule = EmptySerializersModule()

    override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
        val definedIndex = descriptor.getElementAnnotations(index)
            .firstNotNullOfOrNull { it as? GJIndex }

        if (definedIndex != null) {
            elementIndex = definedIndex.value
        } else {
            elementIndex++
        }

        // wait until we know the value isn't null to print its key
        if (!descriptor.getElementDescriptor(index).isNullable) {
            out.append(elementIndex)
            out.append(separator)
        }

        return true
    }

    override fun beginStructure(descriptor: SerialDescriptor): CompositeEncoder {
        separator = if (options?.overrideSeparator != null) {
            options.overrideSeparator
        } else {
            val definedSeparator = descriptor.annotations
                .firstNotNullOfOrNull { it as? GJSeparator }

            definedSeparator?.value ?: ":"
        }

        return this
    }

    private fun cleanValue(value: String): String {
        val initialClean = value
            .replace(separator, "")
            .replace("\u0000", "")
        return if (options?.additionalEscapes != null) {
            options.additionalEscapes.fold(initialClean) {
                cleaned, current -> cleaned.replace(current, "")
            }
        } else {
            initialClean
        }
    }

    override fun encodeBoolean(value: Boolean) = this.encodeValue(if (value) 1 else 0)
    override fun encodeString(value: String) = this.encodeValue(cleanValue(value))

    override fun encodeNull() {}
    override fun encodeNotNullMark() {
        out.append(elementIndex)
        out.append(separator)
    }

    override fun encodeValue(value: Any) {
        out.append(value)
        out.append(separator)
    }

    fun buildString(): String = out.substring(0, out.length - separator.length)
}

@ExperimentalSerializationApi
fun <T> encodeToGJFormat(serializer: SerializationStrategy<T>, value: T, options: GJEncoderOptions? = null): String {
    val encoder = RobtopEncoder(options)
    encoder.encodeSerializableValue(serializer, value)
    return encoder.buildString()
}

@ExperimentalSerializationApi
inline fun <reified T> encodeToGJFormat(value: T, options: GJEncoderOptions? = null) = encodeToGJFormat(serializer(), value, options)

data class GJDecoderOptions(
    val overrideSeparator: String? = null,
)

@ExperimentalSerializationApi
class RobtopDecoder(val input: String, val options: GJDecoderOptions? = null) : AbstractDecoder() {
    var separator = ":"
    var data = ArrayDeque<String>()
    var initialDataSize = 0

    override val serializersModule: SerializersModule = EmptySerializersModule()

    var mappingCache = HashMap<Int, Int>()
    var cachedDescriptor: SerialDescriptor? = null

    val requiredNullables = mutableSetOf<Int>()
    var remainingNull = false

    override fun decodeString() = data.removeFirst()
    override fun decodeBoolean(): Boolean {
        val next = data.removeFirst()
        return !(next == "0" || next == "false")
    }
    override fun decodeInt() = data.removeFirst().toInt()
    override fun decodeLong() = data.removeFirst().toLong()
    override fun decodeFloat() = data.removeFirst().toFloat()

    override fun decodeNotNullMark(): Boolean = !remainingNull

    fun checkNullableValue(): Int? {
        remainingNull = true
        return requiredNullables.firstOrNull()
    }

    private fun buildCache(descriptor: SerialDescriptor) {
        cachedDescriptor = descriptor

        var decodedIndex = 0
        for (i in 0..<descriptor.elementsCount) {
            val overrideIndex = descriptor.getElementAnnotations(i)
                .firstNotNullOfOrNull { it as? GJIndex }

            if (overrideIndex != null) {
                decodedIndex = overrideIndex.value
            } else {
                decodedIndex++
            }

            if (descriptor.getElementDescriptor(i).isNullable) {
                requiredNullables.add(i)
            }

            mappingCache[decodedIndex] = i
        }
    }

    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        var elementIndex: Int? = null
        while (elementIndex == null) {
            val index = data.removeFirstOrNull()?.toIntOrNull()

            if (index == null && data.isEmpty()) {
                // if we're at the end of the structure and there's a nullable value remaining,
                // select them to clear until none remain
                elementIndex = checkNullableValue()
                    ?: return CompositeDecoder.DECODE_DONE
            } else {
                // make sure we're actually on an index before checking mappings
                val selectedCount = initialDataSize - data.size
                if (selectedCount % 2 == 0) continue

                elementIndex = mappingCache[index]
            }
        }

        requiredNullables.remove(elementIndex)

        return elementIndex
    }

    override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder {
        if (cachedDescriptor != descriptor) {
            buildCache(descriptor)
        }

        separator = if (options?.overrideSeparator != null) {
            options.overrideSeparator
        } else {
            val definedSeparator = descriptor.annotations
                .firstNotNullOfOrNull { it as? GJSeparator }

            definedSeparator?.value ?: ":"
        }

        data = ArrayDeque(input.split(separator))
        initialDataSize = data.size

        return this
    }
}

@ExperimentalSerializationApi
fun <T> decodeFromGJFormat(input: String, options: GJDecoderOptions? = null, deserializer: DeserializationStrategy<T>): T {
    val decoder = RobtopDecoder(input, options)
    return decoder.decodeSerializableValue(deserializer)
}

@ExperimentalSerializationApi
inline fun <reified T> decodeFromGJFormat(input: String, options: GJDecoderOptions? = null): T =
    decodeFromGJFormat(input, options, serializer())