package dev.xyze.lychee.utils.webhook

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray

enum class ComponentType(val value: Int) {
    SECTION(9),
    TEXT_DISPLAY(10),
    THUMBNAIL(11),
    SEPARATOR(14),
    CONTAINER(17),
}

object BaseComponentSerializer : JsonContentPolymorphicSerializer<BaseComponent>(BaseComponent::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<BaseComponent> {
        val type = element.jsonObject["type"]!!.jsonPrimitive.int
        val enumType = ComponentType.entries.find { it.value == type }!!

        return when (enumType) {
            ComponentType.SECTION -> SectionComponent.serializer()
            ComponentType.TEXT_DISPLAY -> TextDisplayComponent.serializer()
            ComponentType.THUMBNAIL -> ThumbnailComponent.serializer()
            ComponentType.SEPARATOR -> SeparatorComponent.serializer()
            ComponentType.CONTAINER -> ContainerComponent.serializer()
        }
    }
}

@Serializable(with = BaseComponentSerializer::class)
sealed class BaseComponent {
    abstract val type: Int
    abstract val id: Int?
}

@Serializable
data class MediaItem(
    val url: String,
)

@Serializable
data class SectionComponent(
    val components: List<BaseComponent> = emptyList(),
    val accessory: BaseComponent,
    override val id: Int? = null,
) : BaseComponent() {
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val type: Int = ComponentType.SECTION.value
}

@Serializable
data class TextDisplayComponent(
    val content: String,
    override val id: Int? = null,

) : BaseComponent() {
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val type: Int = ComponentType.TEXT_DISPLAY.value
}

@Serializable
data class ThumbnailComponent(
    val media: MediaItem,
    val description: String? = null,
    val spoiler: Boolean? = null,
    override val id: Int? = null,

) : BaseComponent() {
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val type: Int = ComponentType.THUMBNAIL.value
}

@Serializable
data class SeparatorComponent(
    val divider: Boolean? = null,
    val spacing: Int? = null,
    override val id: Int? = null,

) : BaseComponent() {
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val type: Int = ComponentType.SEPARATOR.value
}

@Serializable
data class ContainerComponent(
    val components: List<BaseComponent> = emptyList(),
    @SerialName("accent_color")
    val accentColor: Int? = null,
    val spoiler: Boolean? = null,
    override val id: Int? = null,
) : BaseComponent() {
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val type: Int = ComponentType.CONTAINER.value
}

@Serializable
data class MessageAttachment(
    val id: Int,
    val filename: String? = null,
    val description: String? = null,
)

@Serializable
data class ComponentsMessage(
    val components: List<BaseComponent>,
    val attachments: List<MessageAttachment>? = null,
) {
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val flags: Int = 1 shl 15

    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    @SerialName("allowed_mentions")
    val allowedMentions: JsonElement = buildJsonObject {
        putJsonArray("parse") {}
    }
}
