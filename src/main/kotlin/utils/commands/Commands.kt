package dev.xyze.lychee.utils.commands

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.LevelActionsManager
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.utils.webhook.ActionType
import dev.xyze.lychee.utils.webhook.DifficultyType
import dev.xyze.lychee.utils.webhook.RatingType
import org.jooq.lychee.enums.BanTypes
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

    abstract suspend fun onCommand(userInfo: CommandUserInfo, applicationData: ApplicationData, args: List<String>): Boolean
}

class SendCommand : BaseCommand() {
    override val name = "send"

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val isBanned = UsersManager.hasBan(userInfo.userId, BanTypes.SEND, applicationData)
        if (isBanned) {
            return false
        }

        val difficultyName = args.getOrNull(0)?.lowercase() ?: return false
        val (difficulty, demon, auto) = DifficultyType.fromString(difficultyName)?.toGJValues()
            ?: return false
        val stars = args.getOrNull(1)?.toIntOrNull() ?: return false
        val rating = args.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 2) ?: return false
        val reason = args.drop(3).joinToString(" ").takeUnless {
            it.isBlank()
        }

        val sendWebhook = LevelActionsManager.sendLevel(
            userInfo.levelId,
            userInfo.accountId!!,
            userInfo.ip,
            LevelActionsManager.SendLevelParams(
                difficulty = difficulty,
                demon = demon,
                auto = auto,
                stars = stars,
                rating = rating,
                reason = reason
            ),
            applicationData
        )

        if (sendWebhook) {
            val difficultyType = DifficultyType.fromString(difficultyName)
                ?: DifficultyType.NA

            val ratingType = when (rating) {
                1 -> RatingType.FEATURE
                2 -> RatingType.SUPER
                else -> RatingType.NONE
            }

            LevelActionsManager.createRateWebhook(
                ActionType.SEND,
                userInfo.accountId,
                userInfo.levelId,
                difficultyType,
                stars,
                ratingType,
                reason,
                applicationData
            )
        }

        return true
    }
}

class RateCommand : BaseCommand() {
    override val name = "rate"
    override val requiredPermissions = 1

    override suspend fun onCommand(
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

        val originalRating = LevelsManager.getOriginalLevelRating(userInfo.levelId, applicationData)

        LevelsManager.rateLevel(userInfo.levelId, stars, difficulty, demon, auto, rating, applicationData)

        val difficultyType = DifficultyType.fromString(difficultyName)
            ?: DifficultyType.NA

        ActionsManager.insertLevelRate(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            ActionsManager.LevelRateData(
                stars,
                difficultyType.name.lowercase(),
                rating
            ),
            applicationData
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

            LevelActionsManager.createRateWebhook(
                action,
                userInfo.accountId,
                userInfo.levelId,
                webhookDifficulty,
                if (isUnrate) originalRating.stars else stars,
                ratingType,
                reason,
                applicationData
            )
        } else {
            val ratingType = when (rating) {
                1 -> RatingType.FEATURE
                2 -> RatingType.SUPER
                else -> RatingType.NONE
            }

            LevelActionsManager.createRateUpdateWebhook(
                userInfo.accountId,
                userInfo.levelId,
                difficultyType,
                stars,
                ratingType,
                reason,
                applicationData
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
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        // block deleting rated levels
        val rating = LevelsManager.getOriginalLevelRating(userInfo.levelId, applicationData)
        if (rating.stars > 0) {
            return false
        }

        val reason = args.joinToString(" ").takeUnless {
            it.isBlank()
        }

        LevelsManager.markLevelDeleted(userInfo.levelId, applicationData)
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
        LevelActionsManager.createGenericUpdateWebhook(userInfo.accountId!!, userInfo.levelId, "Delete", "deleted", private = true, application = applicationData)

        return true
    }
}

suspend fun updateLevelRating(userInfo: CommandUserInfo, applicationData: ApplicationData, targetRating: Int) {
    LevelsManager.updateLevelRating(userInfo.levelId, targetRating, applicationData)
    ActionsManager.insertLevelRate(
        ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId!!,
            userId = userInfo.userId,
            ip = userInfo.ip
        ),
        userInfo.levelId,
        ActionsManager.LevelRateData(rating = targetRating),
        application = applicationData
    )
}

class UnfeatureCommand : BaseCommand() {
    override val name = "unfeature"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, applicationData, 0)
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Feature",
            "featured",
            applicationData
        )

        return true
    }
}

class FeatureCommand : BaseCommand() {
    override val name = "feature"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, applicationData, 1)
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Feature",
            "featured",
            applicationData
        )

        return true
    }
}

class UnepicCommand : BaseCommand() {
    override val name = "unepic"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, applicationData, 1)
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Unsuper",
            "unsuper'd",
            applicationData
        )

        return true
    }
}

class EpicCommand : BaseCommand() {
    override val name = "epic"

    override val requiredPermissions = 1

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, applicationData, 2)
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Super",
            "super'd",
            applicationData
        )

        return true
    }
}

class NoPointsCommand : BaseCommand() {
    override val name = "nocp"

    override val requiredPermissions = 1

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        LevelPointsManager.toggleHostPoints(userInfo.levelId, true, applicationData)
        ActionsManager.insertLevelRate(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            ActionsManager.LevelRateData(
                disableHostPoints = true,
            ),
            applicationData
        )
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId,
            userInfo.levelId,
            "No Creator Points",
            "give no creator points",
            verb="was set to",
            application = applicationData
        )

        return true
    }
}

class GivePointsCommand : BaseCommand() {
    override val name = "givecp"
    override val requiredPermissions = 1

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        LevelPointsManager.toggleHostPoints(userInfo.levelId, false, applicationData)
        ActionsManager.insertLevelRate(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            ActionsManager.LevelRateData(
                disableHostPoints = false,
            ),
            applicationData
        )
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId,
            userInfo.levelId,
            "Give Creator Points",
            "give creator points",
            verb="was set to",
            application = applicationData
        )

        return true
    }
}

class SharePointsCommand : BaseCommand() {
    override val name = "sharecp"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val targetAcc = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: return false
        val targetId = UsersManager.lookupTarget(targetAcc, applicationData) ?: return false

        LevelPointsManager.sharePoints(userInfo.levelId, targetId, applicationData)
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
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        LevelPointsManager.removeAllShares(userInfo.levelId, applicationData)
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
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val targetAcc = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: return false
        val targetId = UsersManager.lookupTarget(targetAcc, applicationData) ?: return false

        val originalId = LevelsManager.getLevelCreator(userInfo.levelId, applicationData)

        if (originalId == targetId) {
            return true
        }

        LevelPointsManager.changeLevelCreator(userInfo.levelId, targetId, applicationData)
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

class RenameCommand : BaseCommand() {
    override val name = "rename"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val newName = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: return false

        val oldName = LevelsManager.renameLevel(userInfo.levelId, newName, applicationData)
        ActionsManager.insertLevelRename(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            oldName, newName, applicationData
        )

        return true
    }
}

suspend fun changeLevelPassword(userInfo: CommandUserInfo, applicationData: ApplicationData, password: Int) {
    val oldPassword = LevelsManager.changeLevelPassword(userInfo.levelId, password, applicationData)
    ActionsManager.insertLevelPasswordChange(
        ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId!!,
            userId = userInfo.userId,
            ip = userInfo.ip
        ),
        userInfo.levelId, oldPassword, password,
        applicationData
    )
}

class PasswordCommand : BaseCommand() {
    override val name = "pass"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        // format in 1xxxxxx where the x is the password, 0 padded to fix
        val newPasswordPre = args.firstOrNull()?.toIntOrNull() ?: return false
        val passwordString = "1" + newPasswordPre.toString().padStart(6, '0')
        if (passwordString.length != 7) {
            return false
        }

        val newPassword = passwordString.toInt()

        changeLevelPassword(userInfo, applicationData, newPassword)

        return true
    }
}

class RemovePasswordCommand : BaseCommand() {
    override val name = "freecopy"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        changeLevelPassword(userInfo, applicationData, 1)
        return true
    }
}

class DisableCopyCommand : BaseCommand() {
    override val name = "nocopy"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        changeLevelPassword(userInfo, applicationData, 0)
        return true
    }
}

class SongCommand : BaseCommand() {
    override val name = "song"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val newSong = args.firstOrNull()?.toIntOrNull() ?: return false
        val oldSong = LevelsManager.changeLevelSongId(userInfo.levelId, newSong, applicationData)
        ActionsManager.insertLevelSongChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, oldSong, newSong,
            applicationData
        )

        return true
    }
}

class DescriptionCommand : BaseCommand() {
    override val name = "description"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val newDescription = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: return false
        val oldDescription = LevelsManager.changeLevelDescription(userInfo.levelId, newDescription, applicationData)
        ActionsManager.insertLevelDescriptionChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, oldDescription, newDescription,
            applicationData
        )

        return true
    }
}

class UnlistCommand : BaseCommand() {
    override val name = "unlist"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        val rating = LevelsManager.getOriginalLevelRating(userInfo.levelId, applicationData)
        if (rating.stars >= 0) {
            return false
        }

        LevelsManager.updateLevelPublicity(userInfo.levelId, true, applicationData)
        ActionsManager.insertLevelPublicityChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, true,
            applicationData
        )

        return true
    }
}

class PublicCommand : BaseCommand() {
    override val name = "public"
    override val requiredPermissions = 1
    override val allowCreator = true

    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        applicationData: ApplicationData,
        args: List<String>
    ): Boolean {
        LevelsManager.updateLevelPublicity(userInfo.levelId, false, applicationData)
        ActionsManager.insertLevelPublicityChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, false,
            applicationData
        )

        return true
    }
}
