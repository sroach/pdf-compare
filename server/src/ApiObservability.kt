package gy.roach.pdfcompare.server

import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondText
import java.util.UUID
import org.slf4j.LoggerFactory

private val apiRequestLogger = LoggerFactory.getLogger("api-requests")
private val requestIdPattern = Regex("[A-Za-z0-9._-]{1,64}")
private val correlationIdPattern = Regex("[A-Za-z0-9._-]{1,64}")
private val histogramBucketsSeconds = listOf(0.1, 0.5, 1.0, 5.0, 30.0)
private val instrumentedRoutes = listOf("/compare", "/render-page")

internal class ApiRequestObservation {
    var uploadedBytes: Long = 0
}

internal suspend fun ApplicationCall.observeApiRequest(
    route: String,
    action: suspend (ApiRequestObservation) -> Unit,
) {
    val requestId = request.headers["X-Request-ID"]
        ?.takeIf(requestIdPattern::matches)
        ?: UUID.randomUUID().toString()
    val correlationId = request.headers["X-Correlation-ID"]
        ?.takeIf(correlationIdPattern::matches)
        ?: UUID.randomUUID().toString()
    response.headers.append("X-Request-ID", requestId)
    response.headers.append("X-Correlation-ID", correlationId)
    val observation = ApiRequestObservation()
    val startedAtNanos = System.nanoTime()
    try {
        action(observation)
    } finally {
        val durationSeconds = (System.nanoTime() - startedAtNanos) / 1_000_000_000.0
        val status = response.status()?.value ?: 500
        ApiMetrics.record(route, status, durationSeconds, observation.uploadedBytes)
        val outcome = when {
            status >= 500 -> "server_error"
            status >= 400 -> "client_error"
            else -> "success"
        }
        val logMessage = "api_request request_id={} correlation_id={} method={} route={} status={} duration_ms={} upload_bytes={} outcome={}"
        val logArguments = arrayOf<Any?>(
            requestId,
            correlationId,
            "POST",
            route,
            status,
            durationSeconds * 1_000,
            observation.uploadedBytes,
            outcome,
        )
        if (status >= 500) apiRequestLogger.warn(logMessage, *logArguments)
        else apiRequestLogger.info(logMessage, *logArguments)
    }
}

internal suspend fun ApplicationCall.respondMetrics() {
    respondText(
        text = ApiMetrics.prometheusText(),
        contentType = ContentType.parse("text/plain; version=0.0.4; charset=utf-8"),
    )
}

private object ApiMetrics {
    private val lock = Any()
    private val requestsByStatus = mutableMapOf<Pair<String, Int>, Long>()
    private val routeMetrics = instrumentedRoutes.associateWith { RouteMetrics() }

    fun record(route: String, status: Int, durationSeconds: Double, uploadedBytes: Long) = synchronized(lock) {
        requestsByStatus[route to status] = (requestsByStatus[route to status] ?: 0) + 1
        routeMetrics.getValue(route).record(durationSeconds, uploadedBytes)
    }

    fun prometheusText(): String = synchronized(lock) {
        buildString {
            appendLine("# HELP pdf_compare_http_requests_total Total instrumented API requests by route and status.")
            appendLine("# TYPE pdf_compare_http_requests_total counter")
            requestsByStatus.toSortedMap(compareBy<Pair<String, Int>> { it.first }.thenBy { it.second })
                .forEach { (key, count) ->
                    appendLine("pdf_compare_http_requests_total{route=\"${key.first}\",status=\"${key.second}\"} $count")
                }
            appendLine("# HELP pdf_compare_http_request_duration_seconds API request duration in seconds.")
            appendLine("# TYPE pdf_compare_http_request_duration_seconds histogram")
            routeMetrics.forEach { (route, metrics) ->
                histogramBucketsSeconds.forEachIndexed { index, bucket ->
                    appendLine(
                        "pdf_compare_http_request_duration_seconds_bucket{route=\"$route\",le=\"$bucket\"} ${metrics.bucketCounts[index]}",
                    )
                }
                appendLine(
                    "pdf_compare_http_request_duration_seconds_bucket{route=\"$route\",le=\"+Inf\"} ${metrics.count}",
                )
                appendLine("pdf_compare_http_request_duration_seconds_sum{route=\"$route\"} ${metrics.durationSeconds}")
                appendLine("pdf_compare_http_request_duration_seconds_count{route=\"$route\"} ${metrics.count}")
            }
            appendLine("# HELP pdf_compare_uploaded_bytes_total Bytes read from successfully parsed multipart PDF uploads.")
            appendLine("# TYPE pdf_compare_uploaded_bytes_total counter")
            routeMetrics.forEach { (route, metrics) ->
                appendLine("pdf_compare_uploaded_bytes_total{route=\"$route\"} ${metrics.uploadedBytes}")
            }
        }
    }

    private class RouteMetrics {
        var count = 0L
        var durationSeconds = 0.0
        var uploadedBytes = 0L
        val bucketCounts = LongArray(histogramBucketsSeconds.size)

        fun record(duration: Double, bytes: Long) {
            count++
            durationSeconds += duration
            uploadedBytes += bytes
            val bucketIndex = histogramBucketsSeconds.indexOfFirst { duration <= it }
            if (bucketIndex >= 0) {
                for (index in bucketIndex until bucketCounts.size) bucketCounts[index]++
            }
        }
    }
}