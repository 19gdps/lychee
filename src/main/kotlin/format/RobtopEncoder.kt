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
        if (options?.overrideSeparator != null) {
            separator = options.overrideSeparator
        } else {
            val definedSeparator = descriptor.annotations
                .firstNotNullOfOrNull { it as? GJSeparator }

            if (definedSeparator != null) {
                separator = definedSeparator.value
            } else {
                separator = ":"
            }
        }

        return this
    }

    private fun cleanValue(value: String): String {
        val initialClean = value.replace(separator, "")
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

    fun buildString() = out.substring(0, out.length - 1)
}

@ExperimentalSerializationApi
fun <T> encodeToGJFormat(serializer: SerializationStrategy<T>, value: T, options: GJEncoderOptions? = null): String {
    val encoder = RobtopEncoder(options)
    encoder.encodeSerializableValue(serializer, value)
    return encoder.buildString()
}

@ExperimentalSerializationApi
inline fun <reified T> encodeToGJFormat(value: T, options: GJEncoderOptions? = null) = encodeToGJFormat(serializer(), value, options)
