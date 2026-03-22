package dev.xyze.lychee.api.routes

import dev.xyze.lychee.api.models.ShortStatTypes
import dev.xyze.lychee.services.ActionsService
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlin.time.measureTimedValue


fun Application.configureApiActions(actionsService: ActionsService) {
    routing {
        get("/v2/stats") {
            call.respond(actionsService.getFullStats())
        }
        get("/") {
            val fetch = ShortStatTypes.entries.toList().shuffled().take(3)
            val (levelStats, duration) = measureTimedValue { actionsService.getStatsShort(fetch) }

            val statsDesc = levelStats.entries.map { (type, value) ->
                when (type) {
                    ShortStatTypes.TOTAL_LEVELS -> "$value levels"
                    ShortStatTypes.TOTAL_SONGS -> "$value songs"
                    ShortStatTypes.TOTAL_COMMENTS -> "$value comments"
                    ShortStatTypes.TOTAL_USERS -> "$value users"
                    ShortStatTypes.TOTAL_ACCOUNTS -> "$value accounts"
                    ShortStatTypes.STARS_COLLECTED -> "$value stars collected"
                    ShortStatTypes.DEMONS_COLLECTED -> "$value demons collected"
                    ShortStatTypes.POINTS_COLLECTED -> "$value points collected"
                }
            }.toList()

            call.respond("""
                Hello from Lychee! :)

                Source: <https://codeberg.org/qimiko/lychee>

                This server has ${statsDesc[0]}, ${statsDesc[1]}, and ${statsDesc[2]}!
                (Fetched in $duration)
            """.trimIndent())
        }
    }
}