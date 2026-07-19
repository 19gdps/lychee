package dev.xyze.lychee.utils.webhook

import dev.xyze.lychee.api.models.DifficultyType
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

data class CharDefinition(
    val width: Int,
    val height: Int,
    val xOffset: Int,
    val yOffset: Int,
    val xAdvance: Int,
)

// from bigFont-uhd.fnt
val charDefinitions = mapOf(
    Pair(0, CharDefinition(width=98, height=106, xOffset=-0, yOffset=22, xAdvance=84)),
    Pair(1, CharDefinition(width=81, height=103, xOffset=-0, yOffset=24, xAdvance=66)),
    Pair(2, CharDefinition(width=97, height=104, xOffset=-0, yOffset=23, xAdvance=83)),
    Pair(3, CharDefinition(width=97, height=106, xOffset=-0, yOffset=22, xAdvance=82)),
    Pair(4, CharDefinition(width=108, height=103, xOffset=-0, yOffset=24, xAdvance=94)),
    Pair(5, CharDefinition(width=94, height=105, xOffset=-0, yOffset=22, xAdvance=80)),
    Pair(6, CharDefinition(width=99, height=106, xOffset=-0, yOffset=22, xAdvance=85)),
    Pair(7, CharDefinition(width=96, height=103, xOffset=-0, yOffset=24, xAdvance=82)),
    Pair(8, CharDefinition(width=92, height=105, xOffset=-0, yOffset=23, xAdvance=78)),
    Pair(9, CharDefinition(width=99, height=106, xOffset=-0, yOffset=22, xAdvance=84)),
)

const val TEXT_BASE_HEIGHT = 130

fun predetermineWidth(digits: List<Int>): Int {
    if (digits.isEmpty()) {
        return 0
    }

    // we're not using kerning or anything, otherwise this would be a lot longer
    val lastWidth = charDefinitions[digits.last()]?.width ?: 0
    if (digits.size == 1) {
        return lastWidth
    }

    return digits.dropLast(1).sumOf {
        charDefinitions[it]?.xAdvance ?: 0
    } + lastWidth
}

fun buildStarText(num: Int): BufferedImage {
    val digits = num.toString().map { it.digitToInt() }
    val width = predetermineWidth(digits)

    val image = BufferedImage(width, TEXT_BASE_HEIGHT, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        var posX = 0

        for (digit in digits) {
            val letter = charDefinitions[digit]
                ?: continue

            object {}.javaClass.getResourceAsStream("/icons/numbers/$digit.png")?.use { spriteStream ->
                val sprite = ImageIO.read(spriteStream)
                graphics.drawImage(sprite, posX + letter.xOffset, letter.yOffset, null)

                posX += letter.xAdvance
            }
        }
    } finally {
        graphics.dispose()
    }

    return image
}

fun downscaleImage(img: BufferedImage, maxWidth: Int? = null, maxHeight: Int? = null): BufferedImage {
    val scaleFactor = if (maxWidth != null && maxHeight != null) {
        maxOf(img.height / maxHeight.toFloat(), img.width / maxWidth.toFloat())
    } else if (maxWidth != null) {
        img.width / maxWidth.toFloat()
    } else if (maxHeight != null) {
        img.height / maxHeight.toFloat()
    } else null

    if (scaleFactor == null || scaleFactor <= 1)
        return img

    val actualWidth = (img.width / scaleFactor).roundToInt()
    val actualHeight = (img.height / scaleFactor).roundToInt()

    val image = BufferedImage(actualWidth, actualHeight, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()

    try {
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        graphics.drawImage(img, 0, 0, actualWidth, actualHeight, null)
    } finally {
        graphics.dispose()
    }

    return image
}

const val STAR_PADDING = 5

const val RATE_IMAGE_WIDTH = 300
const val RATE_IMAGE_HEIGHT = 300

const val STAR_LABEL_TARGET_HEIGHT = 60

fun buildStarLabel(num: Int): BufferedImage {
    val starText = downscaleImage(buildStarText(num), maxHeight = STAR_LABEL_TARGET_HEIGHT)

    val starSprite = object {}.javaClass.getResourceAsStream("/icons/star_big.png")?.use { spriteStream ->
        val img = ImageIO.read(spriteStream)
        downscaleImage(img, maxHeight = STAR_LABEL_TARGET_HEIGHT)
    } ?: return starText

    val totalWidth = starText.width + STAR_PADDING + starSprite.width
    val image = BufferedImage(totalWidth, max(starText.height, starSprite.height), BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.drawImage(starText, 0, 0, null)
        graphics.drawImage(starSprite, starText.width + STAR_PADDING, 0, null)
    } finally {
        graphics.dispose()
    }

    return image
}

fun buildStarImage(stars: Int, difficulty: DifficultyType, badge: RatingType): ByteArray {
    // the layout is inspired by Rateon, where difficulty name is omitted as Discord components break tall images
    val image = BufferedImage(RATE_IMAGE_WIDTH, RATE_IMAGE_HEIGHT, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        val badgeFilename = when (badge) {
            RatingType.NONE -> null
            RatingType.FEATURE -> "feature"
            RatingType.SUPER -> "super"
        }

        if (badgeFilename != null) {
            object {}.javaClass.getResourceAsStream("/icons/rate/$badgeFilename.png")?.use { spriteStream ->
                val sprite = ImageIO.read(spriteStream)
                val x = (RATE_IMAGE_WIDTH - sprite.width) / 2
                val y = (RATE_IMAGE_HEIGHT - sprite.height) / 2
                graphics.drawImage(sprite, x, y, null)
            }
        }

        if (stars >= 0) {
            val labelImage = downscaleImage(buildStarLabel(stars), maxWidth = 300)
            val x = (RATE_IMAGE_WIDTH - labelImage.width) / 2
            val y = (RATE_IMAGE_HEIGHT - labelImage.height) / 2 + 95
            graphics.drawImage(labelImage, x, y, null)
        }

        val difficultyFilename = difficulty.description
        object {}.javaClass.getResourceAsStream("/icons/difficulty/$difficultyFilename.png")?.use { spriteStream ->
            val sprite = ImageIO.read(spriteStream)
            val x = (RATE_IMAGE_WIDTH - sprite.width) / 2
            val y = (RATE_IMAGE_HEIGHT - sprite.height) / 2 - 23
            graphics.drawImage(sprite, x, y, null)
        }
    } finally {
        graphics.dispose()
    }

    return ByteArrayOutputStream().use { outputStream ->
        ImageIO.write(image, "png", outputStream)
        outputStream.toByteArray()
    }
}
