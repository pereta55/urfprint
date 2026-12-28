package dev.urfprint.android

import dev.urfprint.core.UrfEncoder
import dev.urfprint.core.UrfFormat
import dev.urfprint.core.ipp.IppDecoder
import dev.urfprint.core.ipp.IppRequests
import dev.urfprint.core.ipp.IppResponse
import dev.urfprint.core.ipp.PrinterCaps
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/** The printer answered, but refused the request. */
class IppException(val response: IppResponse) : IOException("Printer said: ${response.statusName}") {
    /** Temporary condition: the same request can succeed later. */
    val isBusy: Boolean get() = response.statusCode in setOf(0x0502, 0x0505, 0x0506, 0x0507)
}

/** Minimal IPP-over-HTTP client built on the core codec. */
object IppClient {

    private val IPP = "application/ipp".toMediaType()
    private val requestIds = AtomicInteger(1)

    // No connection reuse: printers drop idle connections, and a print job must never be resent.
    private val http = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    // Printers with little memory accept data only as fast as they print, and may answer when done.
    private val printHttp = http.newBuilder()
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

    /** Get-Printer-Attributes. Throws if [uri] isn't an IPP printer. */
    fun capabilities(uri: String): PrinterCaps {
        val body = IppRequests.getPrinterAttributes(uri, requestIds.getAndIncrement(), PrinterCaps.REQUESTED).build()
        return PrinterCaps.from(exchange(http.newCall(post(uri, body.toRequestBody(IPP)))))
    }

    /**
     * Print-Job with [copies] collated copies of [urf], a complete URF file of [pageCount] pages.
     * Copies are repeated in the document, because support for the IPP attribute varies.
     */
    fun printJob(
        uri: String,
        jobName: String,
        media: String?,
        urf: File,
        pageCount: Int,
        copies: Int = 1,
        onCall: (Call) -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ) {
        val head = IppRequests.printJob(
            printerUri = uri,
            requestId = requestIds.getAndIncrement(),
            jobName = jobName,
            documentFormat = "image/urf",
            media = media,
        ).build() + UrfEncoder.fileHeader(pageCount * copies)
        val pagesLength = urf.length() - UrfFormat.FILE_HEADER_SIZE

        val body = object : RequestBody() {
            override fun contentType() = IPP

            // A known length avoids chunked encoding, which not every old printer supports.
            override fun contentLength() = head.size + pagesLength * copies
            override fun isOneShot() = true

            override fun writeTo(sink: BufferedSink) {
                sink.write(head)
                val buffer = ByteArray(64 * 1024)
                var sent = 0L
                repeat(copies) {
                    urf.inputStream().use { file ->
                        file.channel.position(UrfFormat.FILE_HEADER_SIZE.toLong())
                        while (true) {
                            val n = file.read(buffer)
                            if (n < 0) break
                            sink.write(buffer, 0, n)
                            sent += n
                            onProgress(sent.toFloat() / (pagesLength * copies))
                        }
                    }
                }
            }
        }
        exchange(printHttp.newCall(post(uri, body)).also(onCall))
    }

    private fun post(ippUri: String, body: RequestBody) = Request.Builder()
        .url(ippUri.replaceFirst("ipp://", "http://"))
        .header("Accept", "application/ipp")
        .post(body)
        .build()

    private fun exchange(call: Call): IppResponse = call.execute().use { http ->
        if (!http.isSuccessful) throw IOException("HTTP error ${http.code}")
        val response = try {
            IppDecoder.parse(http.body!!.bytes())
        } catch (e: IllegalArgumentException) {
            throw IOException("Not an IPP response", e)
        }
        if (!response.isSuccess) throw IppException(response)
        response
    }
}
