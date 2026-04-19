package dev.xyze.lychee.utils

import dev.xyze.lychee.services.ActionsService
import dev.xyze.lychee.services.LevelsService
import dev.xyze.lychee.utils.webhook.ActionType
import dev.xyze.lychee.utils.webhook.DifficultyType
import dev.xyze.lychee.utils.webhook.RatingType
import java.net.InetAddress

data class CommandUserInfo(
    val levelId: Int,
    val userId: Int,
    val accountId: Int?,
    val permissions: Int,
    val ip: InetAddress,
)

abstract class BaseCommand {
    abstract val name: String

    open val requiredPermissions = 0
    open val allowCreator = false

    abstract suspend fun onCommand(levelsService: LevelsService, actionsService: ActionsService, userInfo: CommandUserInfo, args: List<String>): Boolean
}

class SendCommand : BaseCommand() {
    override val name = "send"

    override suspend fun onCommand(
        levelsService: LevelsService,
        actionsService: ActionsService,
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val difficultyName = args.getOrNull(0)?.lowercase() ?: return false
        val (difficulty, demon, auto) = DifficultyType.fromString(difficultyName)?.toGJValues()
            ?: return false
        val stars = args.getOrNull(1)?.toIntOrNull() ?: return false
        val rating = args.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 2) ?: return false
        val reason = args.drop(3).joinToString(" ").takeUnless {
            it.isBlank()
        }

        val sendWebhook = levelsService.sendLevel(
            userInfo.levelId,
            userInfo.accountId!!,
            userInfo.ip,
            LevelsService.SendLevelParams(
                difficulty = difficulty,
                demon = demon,
                auto = auto,
                stars = stars,
                rating = rating,
                reason = reason
            )
        )

        if (sendWebhook) {
            val difficultyType = DifficultyType.fromString(difficultyName)
                ?: DifficultyType.NA

            val ratingType = when (rating) {
                1 -> RatingType.FEATURE
                2 -> RatingType.SUPER
                else -> RatingType.NONE
            }

            levelsService.createRateWebhook(
                ActionType.SEND,
                userInfo.accountId,
                userInfo.levelId,
                difficultyType,
                stars,
                ratingType,
                reason
            )
        }

        return true
    }
}

class RateCommand : BaseCommand() {
    override val name = "rate"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        actionsService: ActionsService,
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val difficultyName = args.getOrNull(0)?.lowercase() ?: return false
        val (difficulty, demon, auto) = DifficultyType.fromString(difficultyName)?.toGJValues()
            ?: return false

        val stars = args.getOrNull(1)?.toIntOrNull() ?: return false
        val rating = args.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 2) ?: return false
        val reason = args.drop(3).joinToString(" ").takeUnless {
            it.isBlank()
        }

        val originalRating = levelsService.getOriginalLevelRating(userInfo.levelId)

        levelsService.rateLevel(userInfo.levelId, stars, difficulty, demon, auto, rating)
        levelsService.updateLevelPoints(userInfo.levelId)

        val difficultyType = DifficultyType.fromString(difficultyName)
            ?: DifficultyType.NA

        actionsService.insertLevelRate(
            ActionsService.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            stars,
            difficultyType,
            rating
        )

        if ((originalRating.stars == 0 || stars == 0) && originalRating.stars != stars) {
            val isUnrate = stars == 0
            val action = if (isUnrate) ActionType.UNRATE else ActionType.RATE

            val webhookDifficulty = if (isUnrate) {
                DifficultyType.fromGJValues(originalRating.difficulty, originalRating.demon, originalRating.auto)
            } else difficultyType

            val webhookRating = if (isUnrate) originalRating.rating else rating
            val ratingType = when (webhookRating) {
                1 -> RatingType.FEATURE
                2 -> RatingType.SUPER
                else -> RatingType.NONE
            }

            levelsService.createRateWebhook(
                action,
                userInfo.accountId,
                userInfo.levelId,
                webhookDifficulty,
                if (isUnrate) originalRating.stars else stars,
                ratingType,
                reason
            )
        } else {
            val ratingType = when (rating) {
                1 -> RatingType.FEATURE
                2 -> RatingType.SUPER
                else -> RatingType.NONE
            }

            levelsService.createRateUpdateWebhook(
                userInfo.accountId,
                userInfo.levelId,
                difficultyType,
                stars,
                ratingType,
                reason
            )
        }

        return true
    }
}


