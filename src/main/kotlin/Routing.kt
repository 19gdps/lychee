package dev.xyze.lychee

import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.gd.models.GJError
import dev.xyze.lychee.gd.models.InvalidGJRequestException
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun isApiPath(call: ApplicationCall): Boolean {
    val path = call.request.path()
    return path.startsWith("/v2") || path.startsWith("/api")
}

suspend fun displayInternalError(call: ApplicationCall, cause: Throwable) {
    call.respondText(text = "500: $cause", status = HttpStatusCode.InternalServerError)
    call.application.environment.log.error("500: ${cause.stackTraceToString()}")
}

fun Application.configureRouting() {
    install(StatusPages) {
        exception<BadRequestException> { call, cause ->
            if (isApiPath(call)) {
                call.respond(FailureResponse(ApiInvalidRequestError()))
            } else {
                call.respondText("-1")
            }
        }

        exception<GJError> { call, cause ->
            call.respondText(cause.errorCode.toString())
        }

        exception<IllegalArgumentException> { call, cause ->
            displayInternalError(call, cause)
        }

        exception<Throwable> { call, cause ->
            displayInternalError(call, cause)
        }
    }
    routing {
        get("/") {
            call.respond("hello from lychee !! :)")
        }
    }
}
