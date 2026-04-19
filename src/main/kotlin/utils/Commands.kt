package dev.xyze.lychee.utils

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.managers.ActionsManager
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

    abstract suspend fun onCommand(levelsService: LevelsService, userInfo: CommandUserInfo, applicationData: ApplicationData, args: List<String>): Boolean
}

class SendCommand : BaseCommand() {
    override val name = "send"

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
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
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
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

        val difficultyType = DifficultyType.fromString(difficultyName)
            ?: DifficultyType.NA

        ActionsManager.insertLevelRate(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            stars,
            difficultyType,
            rating,
            application = applicationData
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

class DeleteCommand : BaseCommand() {
    override val name = "delete"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val reason = args.joinToString(" ").takeUnless {
            it.isBlank()
        }

        levelsService.markLevelDeleted(userInfo.levelId)
        ActionsManager.insertLevelDelete(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            reason,
            applicationData
        )
        levelsService.createGenericUpdateWebhook(userInfo.accountId!!, userInfo.levelId, "Delete", "deleted", private = true)

        return true
    }
}

suspend fun updateLevelRating(levelsService: LevelsService, userInfo: CommandUserInfo, applicationData: ApplicationData, targetRating: Int) {
    levelsService.updateLevelRating(userInfo.levelId, targetRating)
    ActionsManager.insertLevelRate(
        ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId!!,
            userId = userInfo.userId,
            ip = userInfo.ip
        ),
        userInfo.levelId, null,null, targetRating,
        application = applicationData
    )
}

class UnfeatureCommand : BaseCommand() {
    override val name = "unfeature"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(levelsService, userInfo, applicationData, 0)
        levelsService.createGenericUpdateWebhook(userInfo.accountId!!, userInfo.levelId, "Feature", "featured")

        return true
    }
}

class FeatureCommand : BaseCommand() {
    override val name = "feature"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(levelsService, userInfo, applicationData, 1)
        levelsService.createGenericUpdateWebhook(userInfo.accountId!!, userInfo.levelId, "Feature", "featured")

        return true
    }
}

class UnepicCommand : BaseCommand() {
    override val name = "unepic"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(levelsService, userInfo, applicationData, 1)
        levelsService.createGenericUpdateWebhook(userInfo.accountId!!, userInfo.levelId, "Unsuper", "unsuper'd")

        return true
    }
}

class EpicCommand : BaseCommand() {
    override val name = "epic"

    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(levelsService, userInfo, applicationData, 2)
        levelsService.createGenericUpdateWebhook(userInfo.accountId!!, userInfo.levelId, "Super", "super'd")

        return true
    }
}

class NoPointsCommand : BaseCommand() {
    override val name = "nocp"

    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        levelsService.toggleHostPoints(userInfo.levelId, true)
        ActionsManager.insertLevelRate(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, null,null, null, true,
            applicationData
        )
        levelsService.createGenericUpdateWebhook(userInfo.accountId, userInfo.levelId, "No Creator Points", "give no creator points", verb="was set to")

        return true
    }
}

class GivePointsCommand : BaseCommand() {
    override val name = "givecp"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        levelsService.toggleHostPoints(userInfo.levelId, false)
        ActionsManager.insertLevelRate(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, null,null, null, false,
            applicationData
        )
        levelsService.createGenericUpdateWebhook(userInfo.accountId, userInfo.levelId, "Give Creator Points", "give creator points", verb="was set to")

        return true
    }
}

class SharePointsCommand : BaseCommand() {
    override val name = "sharecp"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val targetAcc = args.joinToString(" ")
        val targetId = levelsService.lookupTarget(targetAcc) ?: return false

        levelsService.sharePoints(userInfo.levelId, targetId)
        ActionsManager.insertLevelSharePoints(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, targetId,
            applicationData
        )

        return true
    }
}

class NoSharePointsCommand : BaseCommand() {
    override val name = "noshare"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        levelsService.removeAllShares(userInfo.levelId)
        ActionsManager.insertLevelClearSharePoints(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            applicationData
        )

        return true
    }
}

class SetAccountCommand : BaseCommand() {
    override val name = "setacc"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        levelsService: LevelsService,
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val targetAcc = args.joinToString(" ")
        val targetId = levelsService.lookupTarget(targetAcc) ?: return false

        val originalId = levelsService.getLevelCreator(userInfo.levelId)

        if (originalId == targetId) {
            return true
        }

        levelsService.changeLevelCreator(userInfo.levelId, targetId)
        ActionsManager.insertLevelChangeAccount(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, targetId, originalId,
            applicationData
        )

        return true
    }
}
