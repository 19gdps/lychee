package dev.xyze.lychee

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.server.config.ApplicationConfig
import org.flywaydb.core.Flyway
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL

class ApplicationData(val url: String, val user: String, val pass: String) {
    val dataSource: HikariDataSource
    val dsl: DSLContext

    constructor(config: ApplicationConfig) : this(
        config.property("url").getString(),
        config.property("user").getString(),
        config.property("password").getString()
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