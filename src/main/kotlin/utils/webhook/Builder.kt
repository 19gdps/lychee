package dev.xyze.lychee.utils.webhook

data class EmotesDefinition(
    val star: String? = null,
    val unrate: String? = null,
    val download: String? = null,
    val like: String? = null,
    val time: String? = null,
    val note: String? = null,
)

enum class ActionType {
    SEND,
    RATE,
    UNRATE
}

enum class RatingType {
    NONE,
    FEATURE,
    SUPER
}

data class GJDifficultyValues(
    val difficulty: Int,
    val demon: Boolean,
    val auto: Boolean,
)

enum class DifficultyType(val description: String) {
    NA("na"),
    AUTO("auto"),
    EASY("easy"),
    NORMAL("normal"),
    HARD("hard"),
    HARDER("harder"),
    INSANE("insane"),
    DEMON("demon");

    companion object {
        fun fromString(s: String): DifficultyType? = DifficultyType.entries.find { it.description == s }

        fun fromGJValues(diff: Int, demon: Boolean, auto: Boolean) =
            if (demon) DEMON
            else if (auto) AUTO
            else when (diff) {
                1 -> EASY
                2 -> NORMAL
                3 -> HARD
                4 -> HARDER
                5 -> INSANE
                else -> NA
            }
    }

    fun toGJValues(): GJDifficultyValues = when (this) {
        NA -> GJDifficultyValues(0, demon = false, auto = false)
        EASY -> GJDifficultyValues(1, demon = false, auto = false)
        NORMAL -> GJDifficultyValues(2, demon = false, auto = false)
        HARD -> GJDifficultyValues(3, demon = false, auto = false)
        HARDER -> GJDifficultyValues(4, demon = false, auto = false)
        INSANE -> GJDifficultyValues(5, demon = false, auto = false)
        DEMON -> GJDifficultyValues(5, demon = true, auto = false)
        AUTO -> GJDifficultyValues(1, demon = false, auto = true)
    }
}

enum class LengthType {
    TINY,
    SHORT,
    MEDIUM,
    LONG,
    EXTRA_LONG
}

data class RateWebhookLevel (
    val name: String,
    val author: String,
    var id: Int,
    var downloads: Int,
    var likes: Int,
    var length: LengthType,
    var difficulty: DifficultyType,
    var rating: RatingType,
    var stars: Int,
)

data class RateWebhookSong(
    val title: String,
    val author: String,
)

data class RateWebhookActionBy(
    val name: String,
    val id: Int,
)

fun escapeMarkdown(s: String): String {
    return s
        .replace("\\", "\\\\")
        .replace("_", "\\_")
        .replace("*", "\\*")
}

fun createRateWebhook(
    action: ActionType,
    level: RateWebhookLevel,
    song: RateWebhookSong,
    actionBy: RateWebhookActionBy,
    reason: String? = null,
    emotes: EmotesDefinition? = null,
    toolsUrl: String? = null,
): ComponentsMessage {
    val lengthName = when (level.length) {
        LengthType.TINY -> "Tiny"
        LengthType.SHORT -> "Short"
        LengthType.MEDIUM -> "Medium"
        LengthType.LONG -> "Long"
        LengthType.EXTRA_LONG -> "Extra-Long"
    }
    val formattedLength = lengthName.padStart(10)

    val formatInt = { v: Int ->
        val commas = String.format("%,d", v)
        commas.padStart(10)
    }

    val actionTitle = when (action) {
        ActionType.SEND -> "Sent"
        ActionType.RATE -> "Rated"
        ActionType.UNRATE -> "Unrated"
    }
    val actionSuffix = if (action == ActionType.UNRATE) "" else "!"
    val actionName = "$actionTitle by"

    val actionEmoji = when (action) {
        ActionType.SEND, ActionType.RATE -> emotes?.star ?: "⭐️"
        ActionType.UNRATE -> emotes?.unrate ?: "🚫"
    }

    val difficultyName = level.difficulty.description

    val reasonText = if (reason != null) "_\"${escapeMarkdown(reason)}\"_" else "_No reason provided._"

    val id = if (toolsUrl == null) level.id else "[${level.id}](${toolsUrl}/levels/${level.id})"

    val byLink = if (toolsUrl == null)
        "${escapeMarkdown(actionBy.name)} (${actionBy.id})"
    else "[${escapeMarkdown(actionBy.name)}](${toolsUrl}/accounts/${actionBy.id})"

    val container = ContainerComponent(
        components = listOf(
            TextDisplayComponent("## $actionEmoji Level $actionTitle$actionSuffix\n${reasonText}"),
            SeparatorComponent(divider = true),
            SectionComponent(
                components = listOf(
                    TextDisplayComponent(
                        content = """
                                **__${escapeMarkdown(level.name)}__ by ${escapeMarkdown(level.author)}**
                                **Level ID:** $id

                                ${emotes?.download ?: "⬇️"} `${formatInt(level.downloads)}`
                                ${emotes?.like ?: "👍"} `${formatInt(level.likes)}`
                                ${emotes?.time ?: "🕔"} `$formattedLength`
                            """.trimIndent()
                    )
                ),
                accessory = ThumbnailComponent(
                    media = MediaItem(url = "attachment://diff.png"),
                    description = "$difficultyName ${level.stars} stars"
                ),
            ),
            SeparatorComponent(divider = true),
            TextDisplayComponent(
                """
                        ${emotes?.note ?: "🎵"} _${escapeMarkdown(song.title)}_ by ${escapeMarkdown(song.author)}
                        -# $actionName $byLink
                    """.trimIndent()
            ),
        )
    )

    return ComponentsMessage(
        components = listOf(container)
    )
}

fun getMainSongInfo(audioTrack: Int): RateWebhookSong = when (audioTrack) {
    -1 -> RateWebhookSong(
        "Practice: Stay Inside Me",
        "OcularNebula"
    )
    1 -> RateWebhookSong(
        "Stereo Madness",
        "ForeverBound"
    )
    2 -> RateWebhookSong(
        "Back on Track",
        "DJVI"
    )
    3 -> RateWebhookSong(
        "Polargeist",
        "Step"
    )
    4 -> RateWebhookSong(
        "Dry Out",
        "DJVI"
    )
    5 -> RateWebhookSong(
        "Base after Base",
        "DJVI"
    )
    6 -> RateWebhookSong(
        "Cant Let Go",
        "DJVI"
    )
    7 -> RateWebhookSong(
        "Jumper",
        "Waterflame"
    )
    8 -> RateWebhookSong(
        "Time Machine",
        "Waterflame"
    )
    9 -> RateWebhookSong(
        "Cycles",
        "DJVI"
    )
    10 -> RateWebhookSong(
        "xStep",
        "DJVI"
    )
    11 -> RateWebhookSong(
        "Clutterfunk",
        "Waterflame"
    )
    12 -> RateWebhookSong(
        "Theory of Everything",
        "DJ-Nate"
    )
    13 -> RateWebhookSong(
        "Electroman Adventures",
        "Waterflame"
    )
    14 -> RateWebhookSong(
        "Clubstep",
        "DJ-Nate"
    )
    15 -> RateWebhookSong(
        "Electrodynamix",
        "DJ-Nate"
    )
    16 -> RateWebhookSong(
        "Hexagon Force",
        "Waterflame"
    )
    17 -> RateWebhookSong(
        "Blast Processing",
        "Waterflame"
    )
    18 -> RateWebhookSong(
        "Theory of Everything 2",
        "DJ-Nate"
    )
    19 -> RateWebhookSong(
        "Thumper",
        "Waterflame"
    )
    20 -> RateWebhookSong(
        "Clutterfunk 2",
        "Waterflame"
    )
    21 -> RateWebhookSong(
        "Aura",
        "Creo"
    )
    22 -> RateWebhookSong(
        "Jack Russel",
        "Bossfight"
    )
    23 -> RateWebhookSong(
        "Streetwise",
        "Waterflame"
    )
    else -> RateWebhookSong(
        "Unknown",
        "DJVI"
    )
}
