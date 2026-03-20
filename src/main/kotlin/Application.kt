package dev.xyze.lychee

import io.ktor.server.application.*
import java.nio.file.Paths
import kotlin.io.path.createDirectories

import dev.xyze.lychee.services.*
import dev.xyze.lychee.gd.routes.*
import dev.xyze.lychee.api.routes.*

fun main(args: Array<String>) {
    io.ktor.server.netty.EngineMain.main(args)
}

fun Application.module() {
    val databaseConfig = environment.config.config("database")
    val databaseManager = DatabaseManager(databaseConfig)
    val currentDir = Paths.get("").toAbsolutePath().resolve("data/levels")
    val saveDir = Paths.get("").toAbsolutePath().resolve("data/saves")

    currentDir.createDirectories()
    saveDir.createDirectories()

    val levelsService = LevelsService(databaseManager, currentDir)
    val usersService = UsersService(databaseManager)
    val commentsService = CommentsService(databaseManager)
    val authService = AuthService(databaseManager)
    val accountsService = AccountsService(authService, databaseManager, saveDir)
    val songsService = SongsService(databaseManager)

    configureSerialization()
    configureRouting()

    configureAuthentication(usersService, authService)
    configureLevels(levelsService)
    configureComments(commentsService)
    configureUsers(usersService)
    configureAccounts(accountsService, usersService, authService)
    configureSongs(songsService)

    configureApiAccounts(accountsService, authService)
    configureApiLevels(levelsService)
}
