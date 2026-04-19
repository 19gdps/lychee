package dev.xyze.lychee

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import dev.xyze.lychee.utils.webhook.EmotesDefinition
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.ApplicationConfigurationException
import java.nio.file.Path
import org.flywaydb.core.Flyway
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL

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

class ApplicationData(
    val url: String,
    val user: String,
    val pass: String,
    val webhookConfig: WebhookConfig = WebhookConfig(),
    val saveDirectory: Path,
    val levelsDirectory: Path,
) {
    val dataSource: HikariDataSource
    val dsl: DSLContext

    constructor(config: ApplicationConfig, saveDirectory: Path, levelsDirectory: Path) : this(
        config.config("database").property("url").getString(),
        config.config("database").property("user").getString(),
        config.config("database").property("password").getString(),
        parseWebhookConfig(
            try {
                config.config("webhook")
            } catch (_: ApplicationConfigurationException) {
                null
            }
        ),
        saveDirectory,
        levelsDirectory
    )

    fun migrate() {
        val flyway = Flyway.configure().dataSource(dataSource).load()
        flyway.migrate()
    }

    init {
        val hikariConfig = HikariConfig().apply {
            this.jdbcUrl = url
            this.username = user
            this.password = pass
        }

        this.dataSource = HikariDataSource(hikariConfig)
        this.migrate()

        this.dsl = DSL.using(dataSource, SQLDialect.POSTGRES)
    }
}