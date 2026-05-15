package dev.xyze.lychee

import dev.xyze.lychee.api.models.SuccessResponse
import io.ktor.server.application.*
import java.nio.file.Paths
import kotlin.io.path.createDirectories
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import io.ktor.server.netty.EngineMain

import dev.xyze.lychee.gd.routes.*
import dev.xyze.lychee.api.routes.*
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.utils.commands.*
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

fun main(args: Array<String>) {
    EngineMain.main(args)
}

val TASK_OFFSET_PERIOD = 4.hours
val TASK_WAIT_PERIOD = 24.hours

suspend fun runTasks(applicationData: ApplicationData) {
    while (true) {
        val delayOffset = Random.nextLong(-TASK_OFFSET_PERIOD.inWholeSeconds, TASK_OFFSET_PERIOD.inWholeSeconds)
        val fullDelay = TASK_WAIT_PERIOD + delayOffset.seconds

        delay(fullDelay)

        LevelsManager.clearOldDeletedLevels(applicationData)
        UsersManager.checkIllegalStats(applicationData)
    }
}

fun registerCommands() {
    LevelsManager.registerCommand(SendCommand())
    LevelsManager.registerCommand(RateCommand())
    LevelsManager.registerCommand(DeleteCommand())
    LevelsManager.registerCommand(FeatureCommand())
    LevelsManager.registerCommand(UnfeatureCommand())
    LevelsManager.registerCommand(EpicCommand())
    LevelsManager.registerCommand(UnepicCommand())
    LevelsManager.registerCommand(NoPointsCommand())
    LevelsManager.registerCommand(GivePointsCommand())
    LevelsManager.registerCommand(SharePointsCommand())
    LevelsManager.registerCommand(NoSharePointsCommand())
    LevelsManager.registerCommand(SetAccountCommand())
    LevelsManager.registerCommand(RenameCommand())
    LevelsManager.registerCommand(PasswordCommand())
    LevelsManager.registerCommand(RemovePasswordCommand())
    LevelsManager.registerCommand(DisableCopyCommand())
    LevelsManager.registerCommand(SongCommand())
    LevelsManager.registerCommand(DescriptionCommand())
    LevelsManager.registerCommand(UnlistCommand())
    LevelsManager.registerCommand(PublicCommand())

}

fun Application.module() {
    // we use awt for rate image gen, no need to display a window
    System.setProperty("java.awt.headless", "true")

    val currentDir = Paths.get("").toAbsolutePath().resolve("data/levels")
    val saveDir = Paths.get("").toAbsolutePath().resolve("data/saves")

    currentDir.createDirectories()
    saveDir.createDirectories()

    val applicationData = ApplicationData(environment.config, saveDir, currentDir)

    val cronConfig = environment.config.config("cron")
    val cronToken = cronConfig.propertyOrNull("endpoint_token")?.getString()

    registerCommands()

    configureSerialization()
    configureRouting()

    configureAuthentication(applicationData, cronToken)
    configureLevels(applicationData)
    configureComments(applicationData)
    configureUsers(applicationData)
    configureAccounts(applicationData)
    configureSongs(applicationData)

    configureApiAccounts(applicationData)
    configureApiLevels(applicationData)
    configureApiComments(applicationData)
    configureApiActions(applicationData)
    configureApiSongs(applicationData)
    configureApiUsers(applicationData)

    routing {
        get("/checkUpdate.php") {
            call.respond(buildJsonObject {
                put("version", applicationData.updateConfig?.gameVersion)
                put("download_url", applicationData.generalConfig.toolsPageUrl + "/download")
            })
        }
        get("/v2/latest-update") {
            call.respond(SuccessResponse(buildJsonObject {
                put("version", applicationData.updateConfig?.gameVersion)
                putJsonObject("links") {
                    put("windows", applicationData.updateConfig?.windowsDownload)
                    put("windows_portable", applicationData.updateConfig?.windowsPortableDownload)
                    put("android", applicationData.updateConfig?.androidDownload)
                }
            }))
        }
    }

    val scheduleTasks = cronConfig.property("internal_schedule").getString() == "true"
    if (scheduleTasks) {
        launch {
            runTasks(applicationData)
        }
    }
}
