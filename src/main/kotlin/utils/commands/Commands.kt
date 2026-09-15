package dev.xyze.lychee.utils.commands

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.DifficultyType
import dev.xyze.lychee.managers.ActionsManager
import dev.xyze.lychee.managers.LevelActionsManager
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.utils.webhook.ActionType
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

open class CommandUserError(var displayMessage: String) : Exception("CommandUserError: $displayMessage")

abstract class BaseCommand {
    abstract val name: String
    open val requiredPermissions = 0
    open val allowCreator = false

    context(applicationData: ApplicationData)
    abstract suspend fun onCommand(userInfo: CommandUserInfo, args: List<String>): Boolean
}

class SendCommand : BaseCommand() {
    override val name = "send"

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val isBanned = UsersManager.hasBan(userInfo.userId, BanTypes.SEND)
        if (isBanned) {
            throw CommandUserError("You are send banned")
        }

        val difficultyName = args.getOrNull(0)?.lowercase()
            ?: throw CommandUserError("Missing difficulty")
        val (difficulty, demon, auto) = DifficultyType.fromString(difficultyName)?.toGJValues()
            ?: throw CommandUserError("Invalid difficulty")
        val stars = args.getOrNull(1)?.toIntOrNull()
            ?: throw CommandUserError("Invalid or missing stars")
        val rating = args.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 2)
            ?: throw CommandUserError("Invalid or missing rating")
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
        )

        val difficultyType = DifficultyType.fromString(difficultyName)
            ?: DifficultyType.NA

        val ratingType = when (rating) {
            1 -> RatingType.FEATURE
            2 -> RatingType.SUPER
            else -> RatingType.NONE
        }

        if (sendWebhook) {
            LevelActionsManager.createRateWebhook(
                ActionType.SEND,
                userInfo.accountId,
                userInfo.levelId,
                difficultyType,
                stars,
                ratingType,
                reason,
            )
        } else {
            LevelActionsManager.createResendWebhook(
                userInfo.accountId,
                userInfo.levelId,
                difficultyType,
                stars,
                ratingType,
                reason,
            )
        }

        return true
    }
}

class RateCommand : BaseCommand() {
    override val name = "rate"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val difficultyName = args.getOrNull(0)?.lowercase()
            ?: throw CommandUserError("Missing difficulty")
        val (difficulty, demon, auto) = DifficultyType.fromString(difficultyName)?.toGJValues()
            ?: throw CommandUserError("Invalid difficulty")
        val stars = args.getOrNull(1)?.toIntOrNull()
            ?: throw CommandUserError("Invalid or missing stars")
        val rating = args.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 2)
            ?: throw CommandUserError("Invalid or missing rating")
        val reason = args.drop(3).joinToString(" ").takeUnless {
            it.isBlank()
        }

        val originalRating = LevelsManager.getOriginalLevelRating(userInfo.levelId)

        LevelsManager.rateLevel(userInfo.levelId, stars, difficulty, demon, auto, rating)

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
        )

        // only refresh rate date if the rating is increasing
        if ((originalRating.stars == 0 && stars != 0) || originalRating.rating > rating) {
            LevelsManager.refreshRateDate(userInfo.levelId)
        }

        // only show full webhook in the case that we are either giving the level its full stars, or taking away stars
        if ((originalRating.stars == 0 || stars == 0) && originalRating.stars != stars && !originalRating.reupload) {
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
            )
        }

        return true
    }
}

class DeleteCommand : BaseCommand() {
    override val name = "delete"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        // block deleting rated levels
        val rating = LevelsManager.getOriginalLevelRating(userInfo.levelId)
        if (rating.stars > 0) {
            throw CommandUserError("Cannot delete a rated level")
        }

        val reason = args.joinToString(" ").takeUnless {
            it.isBlank()
        }

        LevelsManager.markLevelDeleted(userInfo.levelId)
        ActionsManager.insertLevelDelete(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            reason,
        )
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Delete",
            "deleted",
            private = true,
            reason = reason,
        )

        return true
    }
}

context(_: ApplicationData)
suspend fun updateLevelRating(userInfo: CommandUserInfo, targetRating: Int) {
    LevelsManager.updateLevelRating(userInfo.levelId, targetRating)
    ActionsManager.insertLevelRate(
        ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId!!,
            userId = userInfo.userId,
            ip = userInfo.ip
        ),
        userInfo.levelId,
        ActionsManager.LevelRateData(rating = targetRating),
    )
}

class UnfeatureCommand : BaseCommand() {
    override val name = "unfeature"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, 0)
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Unfeature",
            "unfeatured",
        )

        return true
    }
}

class FeatureCommand : BaseCommand() {
    override val name = "feature"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, 1)
        LevelsManager.refreshRateDate(userInfo.levelId)

        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Feature",
            "featured",
        )

        return true
    }
}

class UnepicCommand : BaseCommand() {
    override val name = "unepic"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, 1)
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Unsuper",
            "unsuper'd"
        )

        return true
    }
}

class EpicCommand : BaseCommand() {
    override val name = "epic"

    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        updateLevelRating(userInfo, 2)
        LevelsManager.refreshRateDate(userInfo.levelId)

        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId!!,
            userInfo.levelId,
            "Super",
            "super'd",
        )

        return true
    }
}

class NoPointsCommand : BaseCommand() {
    override val name = "nocp"

    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        LevelPointsManager.toggleHostPoints(userInfo.levelId, true)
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
        )
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId,
            userInfo.levelId,
            "No Creator Points",
            "give no creator points",
            verb="was set to",
        )

        return true
    }
}

class GivePointsCommand : BaseCommand() {
    override val name = "givecp"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        LevelPointsManager.toggleHostPoints(userInfo.levelId, false)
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
        )
        LevelActionsManager.createGenericUpdateWebhook(
            userInfo.accountId,
            userInfo.levelId,
            "Give Creator Points",
            "give creator points",
            verb="was set to",
        )

        return true
    }
}

class SharePointsCommand : BaseCommand() {
    override val name = "sharecp"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val targetAcc = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: throw CommandUserError("Missing user")
        val targetId = UsersManager.lookupTarget(targetAcc)
            ?: throw CommandUserError("Failed to lookup user")

        LevelPointsManager.sharePoints(userInfo.levelId, targetId)
        ActionsManager.insertLevelSharePoints(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, targetId,
        )

        return true
    }
}

class NoSharePointsCommand : BaseCommand() {
    override val name = "noshare"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        LevelPointsManager.removeAllShares(userInfo.levelId)
        ActionsManager.insertLevelClearSharePoints(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
        )

        return true
    }
}

class SetAccountCommand : BaseCommand() {
    override val name = "setacc"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val targetAcc = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: throw CommandUserError("Missing user")
        val targetId = UsersManager.lookupTarget(targetAcc)
            ?: throw CommandUserError("Failed to lookup user")

        val originalId = LevelsManager.getLevelCreator(userInfo.levelId)

        if (originalId == targetId) {
            return true
        }

        LevelPointsManager.changeLevelCreator(userInfo.levelId, targetId)
        ActionsManager.insertLevelChangeAccount(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, targetId, originalId,
        )

        return true
    }
}

class RenameCommand : BaseCommand() {
    override val name = "rename"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val newName = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: throw CommandUserError("Missing name")

        val oldName = LevelsManager.renameLevel(userInfo.levelId, newName)
        ActionsManager.insertLevelRename(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            oldName, newName
        )

        return true
    }
}

context(_: ApplicationData)
suspend fun changeLevelPassword(userInfo: CommandUserInfo, password: Int) {
    val oldPassword = LevelsManager.changeLevelPassword(userInfo.levelId, password)
    ActionsManager.insertLevelPasswordChange(
        ActionsManager.ActionsUserIdentifier(
            accountId = userInfo.accountId!!,
            userId = userInfo.userId,
            ip = userInfo.ip
        ),
        userInfo.levelId, oldPassword, password,
    )
}

class PasswordCommand : BaseCommand() {
    override val name = "pass"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        // format in 1xxxxxx where the x is the password, 0 padded to fix
        val newPasswordPre = args.firstOrNull()?.toIntOrNull()
            ?: throw CommandUserError("Invalid password")
        val passwordString = "1" + newPasswordPre.toString().padStart(6, '0')
        if (passwordString.length != 7) {
            throw CommandUserError("Password too long")
        }

        val newPassword = passwordString.toInt()

        changeLevelPassword(userInfo, newPassword)

        return true
    }
}

class RemovePasswordCommand : BaseCommand() {
    override val name = "freecopy"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        changeLevelPassword(userInfo, 1)
        return true
    }
}

class DisableCopyCommand : BaseCommand() {
    override val name = "nocopy"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        changeLevelPassword(userInfo, 0)
        return true
    }
}

class SongCommand : BaseCommand() {
    override val name = "song"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val newSong = args.firstOrNull()?.toIntOrNull()
            ?: throw CommandUserError("Missing song id")
        val oldSong = LevelsManager.changeLevelSongId(userInfo.levelId, newSong)
        ActionsManager.insertLevelSongChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, oldSong, newSong,
        )

        return true
    }
}

class DescriptionCommand : BaseCommand() {
    override val name = "description"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val newDescription = args.joinToString(" ").takeUnless {
            it.isBlank()
        } ?: throw CommandUserError("Missing description")
        val oldDescription = LevelsManager.changeLevelDescription(userInfo.levelId, newDescription)
        ActionsManager.insertLevelDescriptionChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, oldDescription, newDescription,
        )

        return true
    }
}

class UnlistCommand : BaseCommand() {
    override val name = "unlist"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val rating = LevelsManager.getOriginalLevelRating(userInfo.levelId)
        if (rating.stars > 0) {
            throw CommandUserError("Cannot unlist a rated level")
        }

        LevelsManager.updateLevelPublicity(userInfo.levelId, true)
        ActionsManager.insertLevelPublicityChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, true,
        )

        return true
    }
}

class PublicCommand : BaseCommand() {
    override val name = "public"
    override val requiredPermissions = 1
    override val allowCreator = true

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        LevelsManager.updateLevelPublicity(userInfo.levelId, false)
        ActionsManager.insertLevelPublicityChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId, false,
        )

        return true
    }
}


class TagReuploadCommand : BaseCommand() {
    override val name = "reupload"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val wasReupload = LevelsManager.getOriginalLevelRating(userInfo.levelId).reupload
        if (wasReupload) {
            throw CommandUserError("This level was already tagged as a reupload!")
        }

        LevelsManager.updateLevelReupload(userInfo.levelId, true)
        ActionsManager.insertLevelReuploadChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            originalReupload = false, newReupload = true,
        )

        return true
    }
}

class UntagReuploadCommand : BaseCommand() {
    override val name = "unreupload"
    override val requiredPermissions = 1

    context(applicationData: ApplicationData)
    override suspend fun onCommand(
        userInfo: CommandUserInfo,
        args: List<String>
    ): Boolean {
        val wasReupload = LevelsManager.getOriginalLevelRating(userInfo.levelId).reupload
        if (!wasReupload) {
            throw CommandUserError("This level is already not tagged as a reupload!")
        }

        LevelsManager.updateLevelReupload(userInfo.levelId, false)
        ActionsManager.insertLevelReuploadChange(
            ActionsManager.ActionsUserIdentifier(
                accountId = userInfo.accountId!!,
                userId = userInfo.userId,
                ip = userInfo.ip
            ),
            userInfo.levelId,
            originalReupload = true, newReupload = false,
        )

        return true
    }
}