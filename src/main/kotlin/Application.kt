package dev.xyze.lychee

import io.ktor.server.application.*
import java.nio.file.Paths
import kotlin.io.path.createDirectories
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

import dev.xyze.lychee.services.*
import dev.xyze.lychee.gd.routes.*
import dev.xyze.lychee.api.routes.*

fun main(args: Array<String>) {
    io.ktor.server.netty.EngineMain.main(args)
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

fun Application.module() {
    val databaseConfig = environment.config.config("database")
    val databaseManager = DatabaseManager(databaseConfig)
    val currentDir = Paths.get("").toAbsolutePath().resolve("data/levels")
    val saveDir = Paths.get("").toAbsolutePath().resolve("data/saves")

    val cronConfig = environment.config.config("cron")
    val cronToken = cronConfig.propertyOrNull("endpoint_token")?.getString()

    currentDir.createDirectories()
    saveDir.createDirectories()

    val actionsService = ActionsService(databaseManager)
    val levelsService = LevelsService(databaseManager, actionsService, currentDir)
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

    val scheduleTasks = cronConfig.property("internal_schedule").getString() == "true"
    if (scheduleTasks) {
        launch {
            runTasks(levelsService)
        }
    }
}
