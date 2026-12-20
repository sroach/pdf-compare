package gy.roach.pdfcompare.server

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val MAX_PDF_SIZE_BYTES = 10 * 1024 * 1024
private val requiredUploadNames = setOf("before", "after")

internal fun Route.pdfComparisonRoute(comparisonService: PdfComparisonService) {
    post("/compare") {
        call.observeApiRequest("/compare") { observation ->
            if (!call.validateApiVersion()) return@observeApiRequest

            if (!call.request.contentType().match(ContentType.MultiPart.FormData)) {
                call.respondError(HttpStatusCode.BadRequest, "Expected a multipart/form-data request")
                return@observeApiRequest
            }

            val uploads = try {
                call.readPdfUploads()
            } catch (exception: UploadRequestException) {
                call.respondError(exception.status, exception.message ?: "Invalid PDF upload")
                return@observeApiRequest
            } catch (exception: IOException) {
                call.respondError(HttpStatusCode.BadRequest, "Unable to read multipart upload")
                return@observeApiRequest
            }
            observation.uploadedBytes = uploads.before.size.toLong() + uploads.after.size

            val result = try {
                comparisonService.compare(uploads.before, uploads.after)
            } catch (exception: PdfComparisonException) {
                call.respondError(HttpStatusCode.BadRequest, exception.message ?: "Unable to compare PDFs")
                return@observeApiRequest
            }

            call.respondText(result.toJson(), ContentType.Application.Json)
        }
    }

    post("/render-page") {
        call.observeApiRequest("/render-page") { observation ->
            if (!call.validateApiVersion()) return@observeApiRequest

            if (!call.request.contentType().match(ContentType.MultiPart.FormData)) {
                call.respondError(HttpStatusCode.BadRequest, "Expected a multipart/form-data request")
                return@observeApiRequest
            }

            val upload = try {
                call.readRenderPageUpload()
            } catch (exception: UploadRequestException) {
                call.respondError(exception.status, exception.message ?: "Invalid PDF upload")
                return@observeApiRequest
            } catch (exception: IOException) {
                call.respondError(HttpStatusCode.BadRequest, "Unable to read multipart upload")
                return@observeApiRequest
            }
            observation.uploadedBytes = upload.before.size.toLong() + upload.after.size

            val result = try {
                comparisonService.renderSelectedPage(upload.before, upload.after, upload.pageNumber)
            } catch (exception: PdfComparisonException) {
                call.respondError(HttpStatusCode.BadRequest, exception.message ?: "Unable to render PDF page")
                return@observeApiRequest
            }

            call.respondText(result.toJson(), ContentType.Application.Json)
        }
    }
}

private suspend fun ApplicationCall.validateApiVersion(): Boolean {
    val requestedVersions = request.queryParameters.getAll("api-version") ?: return true
    if (requestedVersions.size == 1 && requestedVersions.single() == "1") return true

    respondError(HttpStatusCode.BadRequest, "Unsupported or repeated api-version; supported value is 1")
    return false
}

private suspend fun ApplicationCall.readPdfUploads(): PdfUploads {
    val uploads = mutableMapOf<String, ByteArray>()
    receiveMultipart().forEachPart { part ->
        try {
            if (part !is PartData.FileItem) {
                throw UploadRequestException(HttpStatusCode.BadRequest, "Only PDF file parts are accepted")
            }
            val name = part.name ?: throw UploadRequestException(
                HttpStatusCode.BadRequest,
                "PDF file parts must be named before or after",
            )
            if (name !in requiredUploadNames) {
                throw UploadRequestException(HttpStatusCode.BadRequest, "Unexpected PDF file field: $name")
            }
            if (name in uploads) {
                throw UploadRequestException(HttpStatusCode.BadRequest, "Duplicate PDF file field: $name")
            }
            uploads[name] = part.provider().readLimitedBytes()
        } finally {
            part.release()
        }
    }

    if (uploads.keys != requiredUploadNames) {
        throw UploadRequestException(HttpStatusCode.BadRequest, "Upload both before and after PDF files")
    }
    return PdfUploads(before = uploads.getValue("before"), after = uploads.getValue("after"))
}

private suspend fun ApplicationCall.readRenderPageUpload(): RenderPageUpload {
    val uploads = mutableMapOf<String, ByteArray>()
    var pageNumberValue: String? = null
    receiveMultipart().forEachPart { part ->
        try {
            when (part) {
                is PartData.FileItem -> {
                    val name = part.name ?: throw UploadRequestException(
                        HttpStatusCode.BadRequest,
                        "PDF file parts must be named before or after",
                    )
                    if (name !in requiredUploadNames) {
                        throw UploadRequestException(HttpStatusCode.BadRequest, "Unexpected PDF file field: $name")
                    }
                    if (name in uploads) {
                        throw UploadRequestException(HttpStatusCode.BadRequest, "Duplicate PDF file field: $name")
                    }
                    uploads[name] = part.provider().readLimitedBytes()
                }

                is PartData.FormItem -> {
                    if (part.name != "pageNumber") {
                        throw UploadRequestException(HttpStatusCode.BadRequest, "Unexpected form field: ${part.name}")
                    }
                    if (pageNumberValue != null) {
                        throw UploadRequestException(HttpStatusCode.BadRequest, "Duplicate pageNumber field")
                    }
                    pageNumberValue = part.value
                }

                else -> throw UploadRequestException(HttpStatusCode.BadRequest, "Only PDF files and pageNumber are accepted")
            }
        } finally {
            part.release()
        }
    }

    if (uploads.keys != requiredUploadNames) {
        throw UploadRequestException(HttpStatusCode.BadRequest, "Upload both before and after PDF files")
    }
    val pageNumber = pageNumberValue?.toIntOrNull()
        ?: throw UploadRequestException(HttpStatusCode.BadRequest, "Provide a valid pageNumber")
    if (pageNumber <= 0) {
        throw UploadRequestException(HttpStatusCode.BadRequest, "pageNumber must be greater than zero")
    }
    return RenderPageUpload(
        before = uploads.getValue("before"),
        after = uploads.getValue("after"),
        pageNumber = pageNumber,
    )
}

private suspend fun ByteReadChannel.readLimitedBytes(): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val bytesRead = readAvailable(buffer, 0, buffer.size)
        if (bytesRead == -1) break
        if (bytesRead == 0) continue
        if (output.size().toLong() + bytesRead > MAX_PDF_SIZE_BYTES) {
            throw UploadRequestException(HttpStatusCode(413, "Payload Too Large"), "Each PDF must be 10 MiB or smaller")
        }
        output.write(buffer, 0, bytesRead)
    }
    return output.toByteArray()
}

private suspend fun ApplicationCall.respondError(status: HttpStatusCode, message: String) {
    respondText(
        text = "{\"error\":${message.toJsonString()}}",
        contentType = ContentType.Application.Json,
        status = status,
    )
}

private data class PdfUploads(val before: ByteArray, val after: ByteArray)

private data class RenderPageUpload(val before: ByteArray, val after: ByteArray, val pageNumber: Int)

private class UploadRequestException(val status: HttpStatusCode, message: String) : Exception(message)