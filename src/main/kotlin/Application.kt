package dev.xyze.lychee

import io.ktor.server.application.*
import java.nio.file.Paths
import kotlin.io.path.createDirectories
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.ApplicationConfigurationException
import io.ktor.server.netty.EngineMain

import dev.xyze.lychee.services.*
import dev.xyze.lychee.gd.routes.*
import dev.xyze.lychee.api.routes.*
import dev.xyze.lychee.utils.*
import dev.xyze.lychee.utils.webhook.EmotesDefinition

fun main(args: Array<String>) {
    EngineMain.main(args)
}

val TASK_OFFSET_PERIOD = 4.hours
val TASK_WAIT_PERIOD = 24.hours

suspend fun runTasks(levelsService: LevelsService) {
    while (true) {
        val delayOffset = Random.nextLong(-TASK_OFFSET_PERIOD.inWholeSeconds, TASK_OFFSET_PERIOD.inWholeSeconds)
        val fullDelay = TASK_WAIT_PERIOD + delayOffset.seconds

        delay(fullDelay)

        levelsService.clearOldDeletedLevels()
    }
}

fun parseWebhookConfig(config: ApplicationConfig?) = config?.run {
    WebhookConfig(
        actionsUrl = propertyOrNull("actions_url")?.getString(),
        sendsUrl = propertyOrNull("sends_url")?.getString(),
        publicActionsUrl = propertyOrNull("public_actions_url")?.getString(),
        emotes = EmotesDefinition(
            star = propertyOrNull("emote_star")?.getString(),
            unrate = propertyOrNull("emote_unrate")?.getString(),
            download = propertyOrNull("emote_download")?.getString(),
            like = propertyOrNull("emote_like")?.getString(),
            time = propertyOrNull("emote_time")?.getString(),
            note = propertyOrNull("emote_note")?.getString()
        ),
    )
} ?: WebhookConfig()

fun registerCommands(levelsService: LevelsService) {
    levelsService.registerCommand(SendCommand())
    levelsService.registerCommand(RateCommand())
    levelsService.registerCommand(DeleteCommand())
    levelsService.registerCommand(FeatureCommand())
    levelsService.registerCommand(UnfeatureCommand())
    levelsService.registerCommand(EpicCommand())
    levelsService.registerCommand(UnepicCommand())
    levelsService.registerCommand(NoPointsCommand())
    levelsService.registerCommand(GivePointsCommand())
    levelsService.registerCommand(SharePointsCommand())
    levelsService.registerCommand(NoSharePointsCommand())
    levelsService.registerCommand(SetAccountCommand())
}

fun Application.module() {
    // we use awt for rate image gen, no need to display a window
    System.setProperty("java.awt.headless", "true")

    val databaseConfig = environment.config.config("database")
    val databaseManager = DatabaseManager(databaseConfig)
    val currentDir = Paths.get("").toAbsolutePath().resolve("data/levels")
    val saveDir = Paths.get("").toAbsolutePath().resolve("data/saves")

    val cronConfig = environment.config.config("cron")
    val cronToken = cronConfig.propertyOrNull("endpoint_token")?.getString()

    currentDir.createDirectories()
    saveDir.createDirectories()

    val webhookConfig = parseWebhookConfig(
        try {
            environment.config.config("webhook")
        } catch (_: ApplicationConfigurationException) {
            null
        }
    )

    val actionsService = ActionsService(databaseManager, webhookConfig)
    val levelsService = LevelsService(databaseManager, actionsService, currentDir)

    registerCommands(levelsService)

    val usersService = UsersService(databaseManager)
    val commentsService = CommentsService(databaseManager, levelsService)
    val authService = AuthService(databaseManager)
    val accountsService = AccountsService(authService, databaseManager, saveDir)
    val songsService = SongsService(databaseManager)

    configureSerialization()
    configureRouting()

    configureAuthentication(usersService, authService, cronToken)
    configureLevels(levelsService, commentsService, actionsService)
    configureComments(commentsService, actionsService)
    configureUsers(usersService)
    configureAccounts(accountsService, usersService, authService)
    configureSongs(songsService)

    configureApiAccounts(accountsService, authService)
    configureApiLevels(levelsService)
    configureApiActions(actionsService)
    configureApiUsers(usersService)

    val scheduleTasks = cronConfig.property("internal_schedule").getString() == "true"
    if (scheduleTasks) {
        launch {
            runTasks(levelsService)
        }
    }
}
