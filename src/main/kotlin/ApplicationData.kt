package dev.xyze.lychee

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import dev.xyze.lychee.plugins.ClientRatelimit
import dev.xyze.lychee.utils.webhook.EmotesDefinition
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.ApplicationConfigurationException
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import java.nio.file.Path
import org.flywaydb.core.Flyway
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.jooq.kotlin.coroutines.transactionCoroutine

data class WebhookConfig(
    val actionsUrl: String? = null,
    val sendsUrl: String? = null,
    val publicActionsUrl: String? = null,

    val emotes: EmotesDefinition? = null
)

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

data class EmailConfig(
    val username: String,
    val password: String,
    val hostName: String,
    val sender: String,
)

fun parseEmailConfig(config: ApplicationConfig?) = config?.run {
    val username = propertyOrNull("username")?.getString() ?: return@run null
    val password = property("password").getString()
    val hostName = property("host").getString()
    val sender = property("sender").getString()

    EmailConfig(username, password, hostName, sender)
}

data class GeneralConfig(
    val toolsPageUrl: String,
    val accountVerification: Boolean,
    val unregisteredSubmissions: Boolean,
    val turnstileSecret: String? = null,
    val contentUrl: String? = null,
    val serverUrl: String? = null,
    val analyticsToken: String? = null,
)

fun parseGeneralConfig(config: ApplicationConfig) = config.run {
    GeneralConfig(
        property("tools_page_base").getString(),
        propertyOrNull("account_verification")?.getString() == "true",
        propertyOrNull("unregisteredSubmissions")?.getString() == "true",
        propertyOrNull("turnstile_secret")?.getString(),
        propertyOrNull("content_url")?.getString(),
        propertyOrNull("server_url")?.getString(),
        propertyOrNull("analytics_token")?.getString(),
    )
}

data class UpdateConfig(
    val gameVersion: String? = null,
    val windowsDownload: String? = null,
    val windowsPortableDownload: String? = null,
    val androidDownload: String? = null,
)

fun parseUpdateConfig(config: ApplicationConfig?) = config?.run {
    UpdateConfig(
        propertyOrNull("game_version")?.getString(),
        propertyOrNull("windows_download")?.getString(),
        propertyOrNull("windows_portable_download")?.getString(),
        propertyOrNull("android_download")?.getString(),
    )
}

fun initDatabase(
    url: String,
    user: String,
    pass: String,
    meterRegistry: MeterRegistry? = null,
): DSLContext {
    val hikariConfig = HikariConfig().apply {
        this.jdbcUrl = url
        this.username = user
        this.password = pass
    }

    if (meterRegistry != null) {
        hikariConfig.metricRegistry = meterRegistry
    }

    val dataSource = HikariDataSource(hikariConfig)
    val flyway = Flyway.configure().dataSource(dataSource).load()
    flyway.migrate()

    return DSL.using(dataSource, SQLDialect.POSTGRES)
}

class ApplicationData(
    val dsl: DSLContext,
    val webhookConfig: WebhookConfig = WebhookConfig(),
    val emailConfig: EmailConfig? = null,
    val generalConfig: GeneralConfig,
    val updateConfig: UpdateConfig? = null,
    val analyticsRegistry: MeterRegistry? = null,
    val saveDirectory: Path,
    val levelsDirectory: Path,
) {
    val webClient = HttpClient(CIO) {
        install(ClientRatelimit)
    }

    constructor(
        url: String,
        username: String,
        password: String,
        saveDirectory: Path,
        levelsDirectory: Path,
    ) : this(
        dsl = initDatabase(url, username, password),
        generalConfig = GeneralConfig(
            toolsPageUrl = "/",
            accountVerification = false,
            unregisteredSubmissions = true,
        ),
        saveDirectory = saveDirectory,
        levelsDirectory = levelsDirectory,
    )

    constructor(
        config: ApplicationConfig,
        saveDirectory: Path,
        levelsDirectory: Path,
        meterRegistry: MeterRegistry? = null,
    ) : this(
        dsl = initDatabase(
            config.config("database").property("url").getString(),
            config.config("database").property("user").getString(),
            config.config("database").property("password").getString(),
            meterRegistry,
        ),
        parseWebhookConfig(
            try {
                config.config("webhook")
            } catch (_: ApplicationConfigurationException) {
                null
            }
        ),
        parseEmailConfig(
            try {
                config.config("email")
            } catch (_: ApplicationConfigurationException) {
                null
            }
        ),
        parseGeneralConfig(config.config("general")),
        parseUpdateConfig(
            try {
                config.config("update")
            } catch (_: ApplicationConfigurationException) {
                null
            }
        ),
        meterRegistry,
        saveDirectory,
        levelsDirectory,
    )

    /**
     * Copies the current ApplicationData instance, but with a transaction attached to it.
     */
    suspend fun <T> withTransaction(block: suspend (ApplicationData) -> T) = dsl.transactionCoroutine { config ->
        val updData = ApplicationData(
            dsl = config.dsl(),
            webhookConfig = webhookConfig,
            emailConfig = emailConfig,
            generalConfig = generalConfig,
            saveDirectory = saveDirectory,
            levelsDirectory = levelsDirectory,
        )

        block(updData)
    }

    suspend fun <T> withTransactionContext(block: suspend context(ApplicationData) () -> T) = dsl.transactionCoroutine { config ->
        val updData = ApplicationData(
            dsl = config.dsl(),
            webhookConfig = webhookConfig,
            emailConfig = emailConfig,
            generalConfig = generalConfig,
            saveDirectory = saveDirectory,
            levelsDirectory = levelsDirectory,
        )

        context(updData) {
            block()
        }
    }
}