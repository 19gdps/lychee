package dev.xyze.lychee

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.Level
import dev.xyze.lychee.api.models.SuccessResponse
import io.ktor.server.application.*
import java.nio.file.Paths
import kotlin.io.path.createDirectories
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.hours
import io.ktor.server.netty.EngineMain

import dev.xyze.lychee.gd.routes.*
import dev.xyze.lychee.api.routes.*
import dev.xyze.lychee.managers.AccountsManager
import dev.xyze.lychee.managers.CronManager
import dev.xyze.lychee.managers.LevelActionsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import dev.xyze.lychee.utils.commands.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.metrics.micrometer.MicrometerMetrics
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.minutes

fun main(args: Array<String>) {
    EngineMain.main(args)
}

val TASK_TICK = 30.minutes

context(_: ApplicationData)
suspend fun runTasks() {
    CronManager.init()

    CronManager.registerTask("auto_ban", 12.hours) {
        UsersManager.checkIllegalStats()
    }

    CronManager.registerTask("clear_old_levels", 24.hours) {
        LevelsManager.clearOldDeletedLevels()
    }

    CronManager.registerTask("clean_old_actions", 24.hours) {
        LevelActionsManager.cleanOldActions()
    }

    CronManager.registerTask("clear_deleted_accounts", 24.hours) {
        AccountsManager.processAccountDeletions()
    }

    while (true) {
        delay(TASK_TICK)

        CronManager.tick()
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
    LevelsManager.registerCommand(TagReuploadCommand())
    LevelsManager.registerCommand(UntagReuploadCommand())
}

fun Application.module() {
    // we use awt for rate image gen, no need to display a window
    System.setProperty("java.awt.headless", "true")

    // enable sql logging when in development (otherwise it spams logs a lot)
    if (this.developmentMode) {
        (LoggerFactory.getILoggerFactory() as LoggerContext)
            .getLogger("org.jooq")
            .level = Level.DEBUG
    }

    val levelsDir = Paths.get("data", "levels").toAbsolutePath().normalize()
    val saveDir = Paths.get("data", "saves").toAbsolutePath().normalize()

    levelsDir.createDirectories()
    saveDir.createDirectories()

    // we need this installed before loading the database
    val meterRegistry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
    install(MicrometerMetrics) {
        registry = meterRegistry
    }

    val applicationData = ApplicationData(environment.config, saveDir, levelsDir, meterRegistry)

    val cronConfig = environment.config.config("cron")
    val cronToken = cronConfig.propertyOrNull("endpoint_token")?.getString()

    registerCommands()

    configureSerialization()
    configureRouting()

    context(applicationData) {
        configureAuthentication(cronToken)

        configureLevels()
        configureComments()
        configureUsers()
        configureAccounts()
        configureSongs()

        configureApiAccounts()
        configureApiLevels()
        configureApiComments()
        configureApiActions()
        configureApiSongs()
        configureApiUsers()
    }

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
        get("/switcher/getInfo.php") {
            call.respond(buildJsonObject {
                put("version", 1)
                put("icon", applicationData.generalConfig.toolsPageUrl + "/switcher-icon.png")
                put("motd", "Welcome to the <cf>1.9 GDPS</c>! Please <cp>read the FAQ</c> on 2.2 usage first.")
            })
        }
        get("/tools/{path...}") {
            val path = call.parameters.getAll("path")
                ?.joinToString("/") ?: ""

            call.respondRedirect("${applicationData.generalConfig.toolsPageUrl}/legacy-redirect/$path", true)
        }
        authenticate("metrics") {
            get("/metrics") {
                call.respond(meterRegistry.scrape())
            }
        }
        get("/health") {
            call.respond(HttpStatusCode.NoContent)
        }
    }

    context(applicationData) {
        val scheduleTasks = cronConfig.property("internal_schedule").getString() == "true"
        if (scheduleTasks) {
            launch {
                runTasks()
            }
        }
    }
}
