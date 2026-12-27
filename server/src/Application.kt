package gy.roach.pdfcompare.server

import gy.roach.pdfcompare.sayHello
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun main() {
    embeddedServer(Netty, port = 8091, host = "0.0.0.0", module = Application::module)
        .start(wait = true)
}

fun Application.module() {
    install(CORS) {
        anyHost()
        allowMethod(HttpMethod.Post)
        allowHeader(HttpHeaders.ContentType)
        allowHeader("X-Request-ID")
        allowHeader("X-Correlation-ID")
        exposeHeader("X-Request-ID")
        exposeHeader("X-Correlation-ID")
    }
    routing {
        get("/") {
            call.respondText(sayHello("Ktor"))
        }
        get("/health/live") {
            call.respondText("{\"status\":\"UP\"}", io.ktor.http.ContentType.Application.Json)
        }
        get("/health/ready") {
            call.respondText("{\"status\":\"UP\"}", io.ktor.http.ContentType.Application.Json)
        }
        get("/metrics") {
            call.respondMetrics()
        }
        pdfComparisonRoute(PdfComparisonService())
    }
}
