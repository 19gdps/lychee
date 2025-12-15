package dev.xyze.lychee.gd.routes

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*

suspend fun listMapPacks(call: RoutingCall): String {

	// page=%i&gameVersion=19&binaryVersion=25&secret=Wmfd2893gb7
	// page=0&gameVersion=19&isVerify=1&secret=Wmfd2893gb7

	return "-1"
}

fun Application.configurePacks() {
    routing {
        post("/getGJMapPacks.php") {
            try {
                call.respondText(listMapPacks(call))
            } catch (e: IllegalArgumentException) {
                call.respondText("-1")
            }
        }
    }
}
