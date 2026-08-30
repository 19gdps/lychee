package dev.xyze.lychee

import io.ktor.server.application.*
import io.ktor.server.auth.authenticate
import io.ktor.server.metrics.micrometer.MicrometerMetrics
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry

context(application: ApplicationData)
fun Application.configureAnalytics() {
    if (application.analyticsRegistry != null) {
        install(MicrometerMetrics) {
            registry = application.analyticsRegistry
        }

        val prometheusMeterRegistry = application.analyticsRegistry as? PrometheusMeterRegistry
        if (prometheusMeterRegistry != null) {
            routing {
                authenticate("metrics") {
                    get("/metrics") {
                        call.respond(prometheusMeterRegistry.scrape())
                    }
                }
            }
        }
    }
}