package dev.urfprint.android

import dev.urfprint.core.ipp.IppDecoder
import dev.urfprint.core.ipp.IppRequests
import dev.urfprint.core.ipp.IppResponse
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/** Minimal IPP-over-HTTP client built on the core codec. */
class IppClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private val ippMedia = "application/ipp".toMediaType()

    fun getPrinterAttributes(uri: String, requested: List<String>? = null, requestId: Int = 1): IppResponse {
        val body = IppRequests.getPrinterAttributes(uri, requestId, requested).build()
        return exchange(uri, body.toRequestBody(ippMedia))
    }

    /**
     * Submit a Print-Job whose document is streamed by [writeDocument] (the URF bytes).
     * The URF document is generated on the fly so we never hold a whole job in memory.
     */
    fun printJob(
        uri: String,
        requestId: Int,
        jobName: String,
        documentFormat: String,
        media: String?,
        copies: Int,
        writeDocument: (OutputStream) -> Unit,
    ): IppResponse {
        val header = IppRequests.printJob(
            printerUri = uri,
            requestId = requestId,
            jobName = jobName,
            documentFormat = documentFormat,
            media = media,
            copies = copies,
        ).build()

        val body = object : RequestBody() {
            override fun contentType() = ippMedia
            override fun contentLength() = -1L
            override fun writeTo(sink: BufferedSink) {
                sink.write(header)
                sink.flush()
                writeDocument(sink.outputStream())
                sink.flush()
            }
        }
        return exchange(uri, body)
    }

    private fun exchange(ippUri: String, body: RequestBody): IppResponse {
        val request = Request.Builder()
            .url(toHttpUrl(ippUri))
            .post(body)
            .header("Accept", "application/ipp")
            .build()

        http.newCall(request).execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (bytes.size < 8) {
                error("IPP response empty (HTTP ${response.code})")
            }
            return IppDecoder.parse(bytes)
        }
    }

    companion object {
        /** `ipp://host:631/path` -> `http://host:631/path`; `ipps://` -> `https://`. */
        fun toHttpUrl(ippUri: String): String = when {
            ippUri.startsWith("ipps://") -> "https://" + ippUri.removePrefix("ipps://")
            ippUri.startsWith("ipp://") -> "http://" + ippUri.removePrefix("ipp://")
            else -> ippUri
        }
    }
}
