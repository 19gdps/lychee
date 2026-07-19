package dev.xyze.lychee

import dev.xyze.lychee.api.models.ApiInternalServerError
import dev.xyze.lychee.api.models.ApiInvalidCredentialsError
import dev.xyze.lychee.api.models.ApiInvalidRequestError
import dev.xyze.lychee.api.models.ApiNotFoundError
import dev.xyze.lychee.api.models.FailureResponse
import dev.xyze.lychee.gd.models.GJError
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.CannotTransformContentToTypeException
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*

fun isApiPath(call: ApplicationCall): Boolean {
    val path = call.request.path().trimStart('/')
    return path.startsWith("v2") || path.startsWith("api")
}

suspend fun displayInternalError(call: ApplicationCall, cause: Throwable) {
    if (isApiPath(call)) {
        call.respond(HttpStatusCode.InternalServerError, FailureResponse(ApiInternalServerError(cause.toString())))
    } else {
        call.respondText("500: $cause", status = HttpStatusCode.InternalServerError)
    }
    call.application.environment.log.error("internal error during request [${call.request.uri}]", cause)
}

fun Application.configureRouting() {
    install(StatusPages) {
        status(HttpStatusCode.Unauthorized) {
            if (isApiPath(call)) {
                call.respond(HttpStatusCode.Unauthorized, FailureResponse(ApiInvalidCredentialsError()))
            } else {
                call.respondText("-1", status = HttpStatusCode.Unauthorized)
            }
        }

        status(HttpStatusCode.NotFound) {
            if (isApiPath(call)) {
                call.respond(HttpStatusCode.NotFound, FailureResponse(ApiNotFoundError()))
            } else {
                call.respondText("-1", status = HttpStatusCode.NotFound)
            }
        }

        exception<BadRequestException> { call, _ ->
            if (isApiPath(call)) {
                call.respond(HttpStatusCode.BadRequest, FailureResponse(ApiInvalidRequestError()))
            } else {
                call.respondText("-1", status = HttpStatusCode.BadRequest)
            }
        }

        exception<CannotTransformContentToTypeException> { call, cause ->
            if (isApiPath(call)) {
                call.respond(HttpStatusCode.UnsupportedMediaType, FailureResponse(ApiInvalidRequestError()))
            } else {
                call.respondText("-1", status = HttpStatusCode.UnsupportedMediaType)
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
}
